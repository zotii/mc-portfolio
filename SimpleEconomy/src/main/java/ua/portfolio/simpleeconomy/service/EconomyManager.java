package ua.portfolio.simpleeconomy.service;

import ua.portfolio.simpleeconomy.storage.AccountSnapshot;
import ua.portfolio.simpleeconomy.storage.SqliteEconomyStorage;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Thread-safe economy coordinator backed by ConcurrentHashMap runtime state and SQLite WAL persistence.
 */
public final class EconomyManager {

    /**
     * Capped safely below 2^53 (9_007_199_254_740_992) so IEEE-754 double preserves exact 1-cent precision.
     */
    public static final long HARD_MAX_BALANCE_CENTS = 9_000_000_000_000_000L;
    public static final double DEFAULT_MAX_BALANCE = 1_000_000_000_000.0d;
    public static final double DEFAULT_STARTING_BALANCE = 100.0d;

    public enum OperationStatus {
        SUCCESS,
        INVALID_AMOUNT,
        INSUFFICIENT_FUNDS,
        MAX_BALANCE_EXCEEDED,
        PLAYER_NOT_FOUND,
        CANNOT_PAY_SELF,
        SHUTTING_DOWN
    }

    public record ParsedAmount(OperationStatus status, long cents) {
        public boolean isSuccess() {
            return status == OperationStatus.SUCCESS;
        }
    }

    public record BalanceMutationResult(
            OperationStatus status,
            long amountCents,
            long balanceCents,
            String playerName
    ) {
        public boolean isSuccess() {
            return status == OperationStatus.SUCCESS;
        }
    }

    public record TransferResult(
            OperationStatus status,
            long amountCents,
            long senderBalanceCents,
            long targetBalanceCents,
            String senderName,
            String targetName
    ) {
        public boolean isSuccess() {
            return status == OperationStatus.SUCCESS;
        }
    }

    private static final class PlayerAccount {
        private final UUID uuid;
        private volatile String username;
        private volatile long balanceCents;
        private volatile long updatedAt;

        private PlayerAccount(UUID uuid, String username, long balanceCents, long updatedAt) {
            this.uuid = uuid;
            this.username = username;
            this.balanceCents = balanceCents;
            this.updatedAt = updatedAt;
        }

        private AccountSnapshot snapshot() {
            return new AccountSnapshot(uuid, username, balanceCents, updatedAt);
        }
    }

    private final SqliteEconomyStorage storage;
    private final PlayerLookup playerLookup;
    private final long startingBalanceCents;
    private final long maxBalanceCents;
    private final String currencySymbol;
    private final String currencySingular;
    private final String currencyPlural;
    private final boolean allowOfflinePlayers;

    private final ConcurrentHashMap<UUID, PlayerAccount> accountsByUuid = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, UUID> uuidByLowerName = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, ReentrantLock> locksByUuid = new ConcurrentHashMap<>();
    private final ReentrantReadWriteLock lifecycleLock = new ReentrantReadWriteLock();
    private final AtomicBoolean acceptingOperations = new AtomicBoolean(true);

    public EconomyManager(
            SqliteEconomyStorage storage,
            PlayerLookup playerLookup,
            double startingBalance,
            double maxBalance,
            String currencySymbol,
            String currencySingular,
            String currencyPlural,
            boolean allowOfflinePlayers
    ) {
        this.storage = Objects.requireNonNull(storage, "storage");
        this.playerLookup = Objects.requireNonNull(playerLookup, "playerLookup");
        this.maxBalanceCents = sanitizeMaxBalanceCents(maxBalance);
        this.startingBalanceCents = sanitizeStartingBalanceCents(startingBalance, this.maxBalanceCents);
        this.currencySymbol = currencySymbol != null ? currencySymbol : "$";
        this.currencySingular = currencySingular != null && !currencySingular.isBlank() ? currencySingular : "Dollar";
        this.currencyPlural = currencyPlural != null && !currencyPlural.isBlank() ? currencyPlural : "Dollars";
        this.allowOfflinePlayers = allowOfflinePlayers;
    }

    private static long sanitizeMaxBalanceCents(double maxBalance) {
        if (!Double.isFinite(maxBalance) || maxBalance <= 0.0d) {
            return BigDecimal.valueOf(DEFAULT_MAX_BALANCE).movePointRight(2).longValue();
        }
        double hardMaxDollars = HARD_MAX_BALANCE_CENTS / 100.0d;
        if (maxBalance >= hardMaxDollars) {
            return HARD_MAX_BALANCE_CENTS;
        }
        long cents = BigDecimal.valueOf(maxBalance)
                .movePointRight(2)
                .setScale(0, RoundingMode.HALF_UP)
                .longValue();
        return Math.max(1L, Math.min(cents, HARD_MAX_BALANCE_CENTS));
    }

    private static long sanitizeStartingBalanceCents(double startingBalance, long maxBalanceCents) {
        if (!Double.isFinite(startingBalance) || startingBalance <= 0.0d) {
            return 0L;
        }
        double maxDollars = maxBalanceCents / 100.0d;
        if (startingBalance >= maxDollars) {
            return maxBalanceCents;
        }
        long cents = BigDecimal.valueOf(startingBalance)
                .movePointRight(2)
                .setScale(0, RoundingMode.HALF_UP)
                .longValue();
        return Math.max(0L, Math.min(cents, maxBalanceCents));
    }

    public void loadInitialAccounts(List<AccountSnapshot> snapshots) {
        Objects.requireNonNull(snapshots, "snapshots");
        for (AccountSnapshot snap : snapshots) {
            PlayerAccount account = new PlayerAccount(
                    snap.uuid(),
                    snap.username(),
                    Math.max(0L, Math.min(snap.balanceCents(), maxBalanceCents)),
                    snap.updatedAt()
            );
            accountsByUuid.put(snap.uuid(), account);
            if (!snap.username().isBlank() && !snap.username().equals(snap.uuid().toString())) {
                uuidByLowerName.put(snap.username().toLowerCase(Locale.ROOT), snap.uuid());
            }
        }
    }

    public void stopAcceptingOperations() {
        lifecycleLock.writeLock().lock();
        try {
            acceptingOperations.set(false);
            storage.stopAcceptingWrites();
        } finally {
            lifecycleLock.writeLock().unlock();
        }
    }

    public long getStartingBalanceCents() {
        return startingBalanceCents;
    }

    public long getMaxBalanceCents() {
        return maxBalanceCents;
    }

    public String getCurrencySymbol() {
        return currencySymbol;
    }

    public String getCurrencySingular() {
        return currencySingular;
    }

    public String getCurrencyPlural() {
        return currencyPlural;
    }

    public boolean isAllowOfflinePlayers() {
        return allowOfflinePlayers;
    }

    /**
     * Parses a user command amount string strictly with BigDecimal (rejecting NaN, Infinity, >2 decimal places,
     * negatives, and zero when allowZero is false).
     */
    public ParsedAmount parseCommandAmount(String input, boolean allowZero) {
        if (input == null || input.isBlank()) {
            return new ParsedAmount(OperationStatus.INVALID_AMOUNT, 0L);
        }
        BigDecimal bd;
        try {
            bd = new BigDecimal(input.trim());
        } catch (NumberFormatException ex) {
            return new ParsedAmount(OperationStatus.INVALID_AMOUNT, 0L);
        }
        if (bd.signum() < 0) {
            return new ParsedAmount(OperationStatus.INVALID_AMOUNT, 0L);
        }
        if (!allowZero && bd.signum() == 0) {
            return new ParsedAmount(OperationStatus.INVALID_AMOUNT, 0L);
        }
        if (bd.signum() == 0) {
            return new ParsedAmount(OperationStatus.SUCCESS, 0L);
        }
        // Reject absurd exponents (e.g. "1e2147483647") before any scale arithmetic can overflow.
        if (bd.signum() != 0 && (long) bd.precision() - (long) bd.scale() > 20L) {
            return new ParsedAmount(OperationStatus.MAX_BALANCE_EXCEEDED, 0L);
        }
        if (bd.signum() != 0 && bd.scale() > 1000) {
            return new ParsedAmount(OperationStatus.INVALID_AMOUNT, 0L);
        }
        long cents;
        try {
            BigDecimal normalized = bd.stripTrailingZeros();
            if (normalized.scale() > 2) {
                return new ParsedAmount(OperationStatus.INVALID_AMOUNT, 0L);
            }
            BigDecimal scaled = bd.movePointRight(2);
            if (scaled.compareTo(BigDecimal.valueOf(maxBalanceCents)) > 0) {
                return new ParsedAmount(OperationStatus.MAX_BALANCE_EXCEEDED, 0L);
            }
            cents = scaled.longValueExact();
        } catch (ArithmeticException ex) {
            return new ParsedAmount(OperationStatus.INVALID_AMOUNT, 0L);
        }
        if (!allowZero && cents <= 0L) {
            return new ParsedAmount(OperationStatus.INVALID_AMOUNT, 0L);
        }
        return new ParsedAmount(OperationStatus.SUCCESS, cents);
    }

    /**
     * Converts a Vault double amount to integer cents, rejecting NaN, Infinity, <= 0, sub-cent 0-rounding, and overflow.
     */
    public ParsedAmount parseVaultPositiveAmount(double amount) {
        if (!Double.isFinite(amount) || amount <= 0.0d) {
            return new ParsedAmount(OperationStatus.INVALID_AMOUNT, 0L);
        }
        if (amount > (HARD_MAX_BALANCE_CENTS / 100.0d)) {
            return new ParsedAmount(OperationStatus.MAX_BALANCE_EXCEEDED, 0L);
        }
        long cents = BigDecimal.valueOf(amount)
                .movePointRight(2)
                .setScale(0, RoundingMode.HALF_UP)
                .longValueExact();
        if (cents <= 0L) {
            return new ParsedAmount(OperationStatus.INVALID_AMOUNT, 0L);
        }
        if (cents > maxBalanceCents) {
            return new ParsedAmount(OperationStatus.MAX_BALANCE_EXCEEDED, 0L);
        }
        return new ParsedAmount(OperationStatus.SUCCESS, cents);
    }

    /**
     * Converts a Vault double amount to non-negative integer cents (used for Vault has(...)).
     */
    public ParsedAmount parseVaultNonNegativeAmount(double amount) {
        if (!Double.isFinite(amount) || amount < 0.0d) {
            return new ParsedAmount(OperationStatus.INVALID_AMOUNT, 0L);
        }
        if (amount > (HARD_MAX_BALANCE_CENTS / 100.0d)) {
            return new ParsedAmount(OperationStatus.MAX_BALANCE_EXCEEDED, 0L);
        }
        long cents = BigDecimal.valueOf(amount)
                .movePointRight(2)
                .setScale(0, RoundingMode.HALF_UP)
                .longValueExact();
        if (cents > maxBalanceCents) {
            return new ParsedAmount(OperationStatus.MAX_BALANCE_EXCEEDED, 0L);
        }
        return new ParsedAmount(OperationStatus.SUCCESS, cents);
    }

    /**
     * Non-blocking 4-step player resolution:
     * 1. Online exact player
     * 2. Cached offline player (Bukkit usercache, no HTTP)
     * 3. Case-insensitive in-memory/SQLite cache
     * 4. Deterministic OfflinePlayer UUID when allow-offline-players is true
     */
    public Optional<ResolvedPlayer> resolvePlayer(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            return Optional.empty();
        }
        String trimmed = rawName.trim();

        Optional<ResolvedPlayer> online = playerLookup.findOnlineExact(trimmed);
        if (online.isPresent()) {
            return online;
        }

        Optional<ResolvedPlayer> cached = playerLookup.findOfflineCached(trimmed);
        if (cached.isPresent()) {
            return cached;
        }

        UUID existingUuid = uuidByLowerName.get(trimmed.toLowerCase(Locale.ROOT));
        if (existingUuid != null) {
            PlayerAccount existingAccount = accountsByUuid.get(existingUuid);
            String canonicalName = existingAccount != null && !existingAccount.username.isBlank()
                    ? existingAccount.username
                    : trimmed;
            return Optional.of(new ResolvedPlayer(existingUuid, canonicalName));
        }

        if (allowOfflinePlayers) {
            UUID offlineUuid = UUID.nameUUIDFromBytes(("OfflinePlayer:" + trimmed).getBytes(StandardCharsets.UTF_8));
            return Optional.of(new ResolvedPlayer(offlineUuid, trimmed));
        }
        return Optional.empty();
    }

    public Collection<String> getKnownPlayerNames() {
        return accountsByUuid.values().stream()
                .map(acc -> acc.username)
                .filter(name -> name != null && !name.isBlank())
                .distinct()
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }

    public boolean hasAccount(UUID uuid) {
        if (uuid == null) {
            return false;
        }
        return accountsByUuid.containsKey(uuid);
    }

    public long getBalanceCents(UUID uuid) {
        if (uuid == null) {
            return 0L;
        }
        ReentrantLock lock = lockFor(uuid);
        lifecycleLock.readLock().lock();
        lock.lock();
        try {
            PlayerAccount account = accountsByUuid.get(uuid);
            return account != null ? account.balanceCents : 0L;
        } finally {
            lock.unlock();
            lifecycleLock.readLock().unlock();
        }
    }

    public boolean has(UUID uuid, long amountCents) {
        if (uuid == null || amountCents < 0L) {
            return false;
        }
        if (amountCents == 0L) {
            return true;
        }
        return getBalanceCents(uuid) >= amountCents;
    }

    public void handlePlayerJoin(UUID uuid, String username) {
        Objects.requireNonNull(uuid, "uuid");
        Objects.requireNonNull(username, "username");
        if (!acceptingOperations.get()) {
            return;
        }
        ReentrantLock lock = lockFor(uuid);
        lifecycleLock.readLock().lock();
        lock.lock();
        try {
            if (!acceptingOperations.get()) {
                return;
            }
            long now = System.currentTimeMillis();
            PlayerAccount existing = accountsByUuid.get(uuid);
            if (existing == null) {
                PlayerAccount created = new PlayerAccount(uuid, username, startingBalanceCents, now);
                accountsByUuid.put(uuid, created);
                if (!username.isBlank()) {
                    uuidByLowerName.put(username.toLowerCase(Locale.ROOT), uuid);
                }
                storage.saveAccountAsync(created.snapshot());
            } else {
                updateUsernameIfChanged(existing, username, now, true);
            }
        } finally {
            lock.unlock();
            lifecycleLock.readLock().unlock();
        }
    }

    public boolean createPlayerAccount(UUID uuid, String usernameHint) {
        if (uuid == null || !acceptingOperations.get()) {
            return false;
        }
        ReentrantLock lock = lockFor(uuid);
        lifecycleLock.readLock().lock();
        lock.lock();
        try {
            if (!acceptingOperations.get()) {
                return false;
            }
            long now = System.currentTimeMillis();
            PlayerAccount existing = accountsByUuid.get(uuid);
            if (existing != null) {
                if (usernameHint != null && !usernameHint.isBlank()) {
                    updateUsernameIfChanged(existing, usernameHint, now, false);
                }
                return true;
            }
            String effectiveName = (usernameHint != null && !usernameHint.isBlank()) ? usernameHint : uuid.toString();
            PlayerAccount created = new PlayerAccount(uuid, effectiveName, startingBalanceCents, now);
            accountsByUuid.put(uuid, created);
            if (usernameHint != null && !usernameHint.isBlank()) {
                uuidByLowerName.put(usernameHint.toLowerCase(Locale.ROOT), uuid);
            }
            storage.saveAccountAsync(created.snapshot());
            return true;
        } finally {
            lock.unlock();
            lifecycleLock.readLock().unlock();
        }
    }

    public BalanceMutationResult deposit(UUID uuid, String usernameHint, long amountCents) {
        if (uuid == null) {
            return new BalanceMutationResult(OperationStatus.PLAYER_NOT_FOUND, 0L, 0L, "");
        }
        if (!acceptingOperations.get()) {
            return new BalanceMutationResult(OperationStatus.SHUTTING_DOWN, 0L, getBalanceCents(uuid), safeName(usernameHint, uuid));
        }
        if (amountCents <= 0L) {
            return new BalanceMutationResult(OperationStatus.INVALID_AMOUNT, 0L, getBalanceCents(uuid), safeName(usernameHint, uuid));
        }
        ReentrantLock lock = lockFor(uuid);
        lifecycleLock.readLock().lock();
        lock.lock();
        try {
            if (!acceptingOperations.get()) {
                return new BalanceMutationResult(OperationStatus.SHUTTING_DOWN, 0L, getBalanceCentsUnlocked(uuid), safeName(usernameHint, uuid));
            }
            long now = System.currentTimeMillis();
            PlayerAccount existing = accountsByUuid.get(uuid);
            long currentCents = existing != null ? existing.balanceCents : 0L;
            String displayName = resolveDisplayName(existing, usernameHint, uuid);

            if (currentCents > maxBalanceCents - amountCents) {
                return new BalanceMutationResult(OperationStatus.MAX_BALANCE_EXCEEDED, 0L, currentCents, displayName);
            }

            long newCents = currentCents + amountCents;
            if (existing == null) {
                String storedName = (usernameHint != null && !usernameHint.isBlank()) ? usernameHint : uuid.toString();
                PlayerAccount created = new PlayerAccount(uuid, storedName, newCents, now);
                accountsByUuid.put(uuid, created);
                if (usernameHint != null && !usernameHint.isBlank()) {
                    uuidByLowerName.put(usernameHint.toLowerCase(Locale.ROOT), uuid);
                }
                storage.saveAccountAsync(created.snapshot());
                return new BalanceMutationResult(OperationStatus.SUCCESS, amountCents, newCents, storedName);
            } else {
                existing.balanceCents = newCents;
                existing.updatedAt = now;
                if (usernameHint != null && !usernameHint.isBlank()) {
                    updateUsernameInPlace(existing, usernameHint);
                }
                storage.saveAccountAsync(existing.snapshot());
                return new BalanceMutationResult(OperationStatus.SUCCESS, amountCents, newCents, existing.username);
            }
        } finally {
            lock.unlock();
            lifecycleLock.readLock().unlock();
        }
    }

    public BalanceMutationResult withdraw(UUID uuid, String usernameHint, long amountCents) {
        if (uuid == null) {
            return new BalanceMutationResult(OperationStatus.PLAYER_NOT_FOUND, 0L, 0L, "");
        }
        if (!acceptingOperations.get()) {
            return new BalanceMutationResult(OperationStatus.SHUTTING_DOWN, 0L, getBalanceCents(uuid), safeName(usernameHint, uuid));
        }
        if (amountCents <= 0L) {
            return new BalanceMutationResult(OperationStatus.INVALID_AMOUNT, 0L, getBalanceCents(uuid), safeName(usernameHint, uuid));
        }
        ReentrantLock lock = lockFor(uuid);
        lifecycleLock.readLock().lock();
        lock.lock();
        try {
            if (!acceptingOperations.get()) {
                return new BalanceMutationResult(OperationStatus.SHUTTING_DOWN, 0L, getBalanceCentsUnlocked(uuid), safeName(usernameHint, uuid));
            }
            PlayerAccount existing = accountsByUuid.get(uuid);
            long currentCents = existing != null ? existing.balanceCents : 0L;
            String displayName = resolveDisplayName(existing, usernameHint, uuid);

            if (existing == null || currentCents < amountCents) {
                return new BalanceMutationResult(OperationStatus.INSUFFICIENT_FUNDS, 0L, currentCents, displayName);
            }

            long now = System.currentTimeMillis();
            long newCents = currentCents - amountCents;
            existing.balanceCents = newCents;
            existing.updatedAt = now;
            if (usernameHint != null && !usernameHint.isBlank()) {
                updateUsernameInPlace(existing, usernameHint);
            }
            storage.saveAccountAsync(existing.snapshot());
            return new BalanceMutationResult(OperationStatus.SUCCESS, amountCents, newCents, existing.username);
        } finally {
            lock.unlock();
            lifecycleLock.readLock().unlock();
        }
    }

    public BalanceMutationResult setBalance(UUID uuid, String usernameHint, long newBalanceCents) {
        if (uuid == null) {
            return new BalanceMutationResult(OperationStatus.PLAYER_NOT_FOUND, 0L, 0L, "");
        }
        if (!acceptingOperations.get()) {
            return new BalanceMutationResult(OperationStatus.SHUTTING_DOWN, 0L, getBalanceCents(uuid), safeName(usernameHint, uuid));
        }
        if (newBalanceCents < 0L) {
            return new BalanceMutationResult(OperationStatus.INVALID_AMOUNT, 0L, getBalanceCents(uuid), safeName(usernameHint, uuid));
        }
        if (newBalanceCents > maxBalanceCents) {
            return new BalanceMutationResult(OperationStatus.MAX_BALANCE_EXCEEDED, 0L, getBalanceCents(uuid), safeName(usernameHint, uuid));
        }
        ReentrantLock lock = lockFor(uuid);
        lifecycleLock.readLock().lock();
        lock.lock();
        try {
            if (!acceptingOperations.get()) {
                return new BalanceMutationResult(OperationStatus.SHUTTING_DOWN, 0L, getBalanceCentsUnlocked(uuid), safeName(usernameHint, uuid));
            }
            long now = System.currentTimeMillis();
            PlayerAccount existing = accountsByUuid.get(uuid);
            if (existing == null) {
                String storedName = (usernameHint != null && !usernameHint.isBlank()) ? usernameHint : uuid.toString();
                PlayerAccount created = new PlayerAccount(uuid, storedName, newBalanceCents, now);
                accountsByUuid.put(uuid, created);
                if (usernameHint != null && !usernameHint.isBlank()) {
                    uuidByLowerName.put(usernameHint.toLowerCase(Locale.ROOT), uuid);
                }
                storage.saveAccountAsync(created.snapshot());
                return new BalanceMutationResult(OperationStatus.SUCCESS, newBalanceCents, newBalanceCents, storedName);
            } else {
                existing.balanceCents = newBalanceCents;
                existing.updatedAt = now;
                if (usernameHint != null && !usernameHint.isBlank()) {
                    updateUsernameInPlace(existing, usernameHint);
                }
                storage.saveAccountAsync(existing.snapshot());
                return new BalanceMutationResult(OperationStatus.SUCCESS, newBalanceCents, newBalanceCents, existing.username);
            }
        } finally {
            lock.unlock();
            lifecycleLock.readLock().unlock();
        }
    }

    public TransferResult transfer(
            UUID fromUuid,
            String fromNameHint,
            UUID toUuid,
            String toNameHint,
            long amountCents
    ) {
        if (fromUuid == null || toUuid == null) {
            return new TransferResult(OperationStatus.PLAYER_NOT_FOUND, 0L, 0L, 0L,
                    fromNameHint != null ? fromNameHint : "", toNameHint != null ? toNameHint : "");
        }
        if (fromUuid.equals(toUuid)) {
            long bal = getBalanceCents(fromUuid);
            return new TransferResult(OperationStatus.CANNOT_PAY_SELF, 0L, bal, bal,
                    safeName(fromNameHint, fromUuid), safeName(toNameHint, toUuid));
        }
        if (!acceptingOperations.get()) {
            return new TransferResult(OperationStatus.SHUTTING_DOWN, 0L,
                    getBalanceCents(fromUuid), getBalanceCents(toUuid),
                    safeName(fromNameHint, fromUuid), safeName(toNameHint, toUuid));
        }
        if (amountCents <= 0L) {
            return new TransferResult(OperationStatus.INVALID_AMOUNT, 0L,
                    getBalanceCents(fromUuid), getBalanceCents(toUuid),
                    safeName(fromNameHint, fromUuid), safeName(toNameHint, toUuid));
        }

        UUID first = fromUuid.compareTo(toUuid) < 0 ? fromUuid : toUuid;
        UUID second = fromUuid.compareTo(toUuid) < 0 ? toUuid : fromUuid;
        ReentrantLock firstLock = lockFor(first);
        ReentrantLock secondLock = lockFor(second);

        lifecycleLock.readLock().lock();
        firstLock.lock();
        try {
            secondLock.lock();
            try {
                if (!acceptingOperations.get()) {
                    return new TransferResult(OperationStatus.SHUTTING_DOWN, 0L,
                            getBalanceCentsUnlocked(fromUuid), getBalanceCentsUnlocked(toUuid),
                            safeName(fromNameHint, fromUuid), safeName(toNameHint, toUuid));
                }
                PlayerAccount fromAccount = accountsByUuid.get(fromUuid);
                PlayerAccount toAccount = accountsByUuid.get(toUuid);
                long fromBalance = fromAccount != null ? fromAccount.balanceCents : 0L;
                long toBalance = toAccount != null ? toAccount.balanceCents : 0L;
                String fromDisplay = resolveDisplayName(fromAccount, fromNameHint, fromUuid);
                String toDisplay = resolveDisplayName(toAccount, toNameHint, toUuid);

                if (fromAccount == null || fromBalance < amountCents) {
                    return new TransferResult(OperationStatus.INSUFFICIENT_FUNDS, 0L, fromBalance, toBalance, fromDisplay, toDisplay);
                }
                if (toBalance > maxBalanceCents - amountCents) {
                    return new TransferResult(OperationStatus.MAX_BALANCE_EXCEEDED, 0L, fromBalance, toBalance, fromDisplay, toDisplay);
                }

                long now = System.currentTimeMillis();
                long newFromBalance = fromBalance - amountCents;
                long newToBalance = toBalance + amountCents;

                fromAccount.balanceCents = newFromBalance;
                fromAccount.updatedAt = now;
                if (fromNameHint != null && !fromNameHint.isBlank()) {
                    updateUsernameInPlace(fromAccount, fromNameHint);
                }

                if (toAccount == null) {
                    String storedToName = (toNameHint != null && !toNameHint.isBlank()) ? toNameHint : toUuid.toString();
                    toAccount = new PlayerAccount(toUuid, storedToName, newToBalance, now);
                    accountsByUuid.put(toUuid, toAccount);
                    if (toNameHint != null && !toNameHint.isBlank()) {
                        uuidByLowerName.put(toNameHint.toLowerCase(Locale.ROOT), toUuid);
                    }
                } else {
                    toAccount.balanceCents = newToBalance;
                    toAccount.updatedAt = now;
                    if (toNameHint != null && !toNameHint.isBlank()) {
                        updateUsernameInPlace(toAccount, toNameHint);
                    }
                }

                storage.saveTransferAsync(fromAccount.snapshot(), toAccount.snapshot());
                return new TransferResult(
                        OperationStatus.SUCCESS,
                        amountCents,
                        newFromBalance,
                        newToBalance,
                        fromAccount.username,
                        toAccount.username
                );
            } finally {
                secondLock.unlock();
            }
        } finally {
            firstLock.unlock();
            lifecycleLock.readLock().unlock();
        }
    }

    public String formatCents(long cents) {
        boolean negative = cents < 0L;
        long abs = Math.abs(cents);
        BigDecimal value = BigDecimal.valueOf(abs, 2);
        DecimalFormat df = new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.US));
        return (negative ? "-" : "") + currencySymbol + df.format(value);
    }

    public String formatAmount(double amount) {
        if (!Double.isFinite(amount)) {
            return currencySymbol + "0.00";
        }
        BigDecimal value = BigDecimal.valueOf(amount).setScale(2, RoundingMode.HALF_UP);
        boolean negative = value.signum() < 0;
        DecimalFormat df = new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.US));
        return (negative ? "-" : "") + currencySymbol + df.format(value.abs());
    }

    public static double centsToDouble(long cents) {
        return cents / 100.0d;
    }

    public List<AccountSnapshot> getTopBalances(int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 50));
        return accountsByUuid.values().stream()
                .map(PlayerAccount::snapshot)
                .sorted(java.util.Comparator.comparingLong(AccountSnapshot::balanceCents).reversed()
                        .thenComparing(AccountSnapshot::username, String.CASE_INSENSITIVE_ORDER))
                .limit(safeLimit)
                .toList();
    }

    private ReentrantLock lockFor(UUID uuid) {
        return locksByUuid.computeIfAbsent(uuid, ignored -> new ReentrantLock());
    }

    private long getBalanceCentsUnlocked(UUID uuid) {
        PlayerAccount account = accountsByUuid.get(uuid);
        return account != null ? account.balanceCents : 0L;
    }

    private void updateUsernameIfChanged(PlayerAccount account, String newUsername, long now, boolean persistOnChange) {
        if (newUsername == null || newUsername.isBlank()) {
            return;
        }
        String oldUsername = account.username;
        if (!newUsername.equals(oldUsername)) {
            updateUsernameInPlace(account, newUsername);
            account.updatedAt = now;
            if (persistOnChange) {
                storage.saveAccountAsync(account.snapshot());
            }
        } else {
            uuidByLowerName.putIfAbsent(newUsername.toLowerCase(Locale.ROOT), account.uuid);
        }
    }

    private void updateUsernameInPlace(PlayerAccount account, String newUsername) {
        String oldUsername = account.username;
        if (oldUsername != null && !oldUsername.isBlank()) {
            String oldLower = oldUsername.toLowerCase(Locale.ROOT);
            String newLower = newUsername.toLowerCase(Locale.ROOT);
            if (!oldLower.equals(newLower)) {
                if (uuidByLowerName.remove(oldLower, account.uuid)) {
                    // Another account may still use the old name (name collision): re-point the index to it
                    // so that account does not become unreachable by name.
                    for (PlayerAccount other : accountsByUuid.values()) {
                        if (other != account && other.username != null
                                && other.username.toLowerCase(Locale.ROOT).equals(oldLower)) {
                            uuidByLowerName.putIfAbsent(oldLower, other.uuid);
                            break;
                        }
                    }
                }
            }
        }
        account.username = newUsername;
        uuidByLowerName.put(newUsername.toLowerCase(Locale.ROOT), account.uuid);
    }

    private static String resolveDisplayName(PlayerAccount existing, String hint, UUID uuid) {
        if (existing != null && existing.username != null && !existing.username.isBlank()) {
            return existing.username;
        }
        return safeName(hint, uuid);
    }

    private static String safeName(String hint, UUID uuid) {
        return (hint != null && !hint.isBlank()) ? hint : uuid.toString();
    }
}
