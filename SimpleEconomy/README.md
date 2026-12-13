# SimpleEconomy

Lightweight economy plugin for **Paper / Purpur `1.21.4 – 26.3`** (Java 21+). Player balances are stored in a local **SQLite** database (WAL mode, async single-writer thread), and the plugin registers itself as a **Vault** economy provider so any Vault-compatible plugin (e.g. ShopGUI) can use it.

## Features
- SQLite storage (`plugins/SimpleEconomy/economy.db`) – no external database needed
- Balances stored as integer cents (no floating-point rounding errors)
- Starting balance and maximum balance limits
- `/pay` between players, admin `/eco give|take|set`
- Offline player support (optional)
- Vault / VaultUnlocked economy provider
- All messages in `messages.yml` with `&` color codes, `&#RRGGBB` hex and MiniMessage tags

## Requirements
- Paper / Purpur `1.21.4 – 26.3`, Java 21+ (compiled against Paper `1.21.4` API as Java 21 bytecode; verified live on Paper `26.3`)
- Optional: [VaultUnlocked](https://modrinth.com/plugin/vaultunlocked) (or Vault) for integration with other plugins

## Commands
| Command | Description | Permission |
|---|---|---|
| `/balance [player]` (aliases `/bal`, `/money`) | Show your balance, or another player's | `simpleeconomy.balance` / `simpleeconomy.balance.others` |
| `/baltop [limit]` (aliases `/balancetop`, `/moneytop`) | Show the richest players leaderboard | `simpleeconomy.baltop` |
| `/pay <player> <amount>` | Send money to another player | `simpleeconomy.pay` |
| `/eco give <player> <amount>` | Add money | `simpleeconomy.eco` |
| `/eco take <player> <amount>` | Remove money | `simpleeconomy.eco` |
| `/eco set <player> <amount>` | Set exact balance | `simpleeconomy.eco` |

Amounts accept up to 2 decimal places (e.g. `19.99`). Negative, NaN, Infinity and over-limit values are rejected.

## Permissions
| Permission | Default | Description |
|---|---|---|
| `simpleeconomy.balance` | everyone | Check own balance |
| `simpleeconomy.balance.others` | op | Check other players' balance |
| `simpleeconomy.pay` | everyone | Pay other players |
| `simpleeconomy.eco` | op | Admin commands |
| `simpleeconomy.admin` | op | All of the above |

## Configuration (`config.yml`)
```yaml
starting-balance: 100.0
max-balance: 1000000000000.0
currency-symbol: "$"
currency-singular: "Dollar"
currency-plural: "Dollars"
allow-offline-players: true
```

## PlaceholderAPI (Optional)
- `%simpleeconomy_balance%` / `%simpleeconomy_balance_formatted%`
- `%simpleeconomy_balance_raw%`

## Building
```bash
./gradlew clean build
```
Output: `build/libs/SimpleEconomy-1.0.0.jar`
