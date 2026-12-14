# SimpleBounties

Player **Bounty Board GUI (`/bounty`)** plugin for **Paper / Purpur `1.21.4 – 26.3`** (Java 21+) with stacked bounties, creation & claim taxes, same-IP anti-farm protection, victim player-head drops, a RAM-cached async SQLite WAL store, Vault integration, and PlaceholderAPI support.

## Features
- **Interactive 54-Slot Bounty Board (`/bounty`):** Displays active hunted players as Player Heads with total reward, contributor count, and remaining time — plus pagination, Sort toggle (`Highest Bounty` / `Newest Updated`), hidden filler tooltips, and full click/drag exploit blocking.
- **Stackable Bounties & Economy Sinks (`/bounty set <player> <amount>`):** Configurable min/max caps, creation tax %, placement cooldown, self-bounty blocking, and atomic rollback if Vault withdrawal/overflow checks trigger.
- **Atomic PvP Claim & Anti-Farm Guard:** `ConcurrentHashMap` atomic claim guarantees a bounty can only be claimed once per kill; optional `anti-farm-same-ip` blocks alt-account farming, and optional `drop-victim-head` drops a custom trophy head.
- **RAM-Cached Async SQLite WAL (`bounties.db`):** Zero main-thread database I/O during gameplay, periodic expiry sweep, and `/bounty top` hunter leaderboard persisted across restarts.
- **PlaceholderAPI Hooks:** `%simplebounties_bounty%`, `%simplebounties_bounty_formatted%`, `%simplebounties_claimed%`, `%simplebounties_earned%`, `%simplebounties_active_count%`.

## Requirements
- Paper / Purpur `1.21.4 – 26.3`, Java 21+ (compiled strictly against Paper `1.21.4` API as Java 21 bytecode; verified live on Paper `26.3`)
- Vault / VaultUnlocked + an economy plugin (e.g. `SimpleEconomy`)
- Optional: PlaceholderAPI

## Commands & Permissions
| Command | Description | Permission |
|---|---|---|
| `/bounty` (`/bounties`, `/sb`) | Open the Bounty Board GUI | `simplebounties.use` |
| `/bounty set <player> <amount>` | Place or add to a player's bounty | `simplebounties.set` |
| `/bounty check <player>` | Check a player's current active bounty | `simplebounties.use` |
| `/bounty top` | Show the top bounty hunters leaderboard | `simplebounties.use` |
| `/bounty remove <player>` | Remove an active bounty (admin) | `simplebounties.admin` |
| `/bounty reload` | Reload `config.yml` and `messages.yml` | `simplebounties.admin` |

## Example `config.yml`
```yaml
currency-symbol: "$"
min-bounty: 50.0
max-bounty: 1000000.0
creation-tax-percent: 5.0
claim-tax-percent: 0.0
expiry-hours: 168
set-cooldown-seconds: 30
anti-farm-same-ip: true
drop-victim-head: true
```

## Build
```bash
cd SimpleBounties
gradle clean build
# Output: SimpleBounties/build/libs/SimpleBounties-1.0.0.jar
```
