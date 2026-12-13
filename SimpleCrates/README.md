# SimpleCrates

Crate & daily-reward plugin for **Paper / Purpur `1.21.4 – 26.3`** (Java 21+) with unforgeable **PersistentDataContainer (PDC)** physical keys, SQLite virtual keys, animated roulette spin GUI, reward preview GUI, world crate block protection, and Vault economy payouts.

## Features
- **Multiple configurable crates** (`vote`, `mythic`, or any custom crate in `config.yml`) with weighted random drops
- **Unforgeable physical keys** tagged via Paper `PersistentDataContainer` (cannot be faked on an anvil, placed as blocks, crafted, autocrafted, or traded to villagers)
- **RAM-cached async SQLite virtual keys** (`crates.db`, WAL mode, zero main-thread DB I/O) — works even for offline players
- **Animated 27-slot Spin GUI** with decelerating reel, enchanted/lore custom rewards, sounds, and disconnect/early-close safety (rewards are never lost or double-granted)
- **Preview GUI** (left-click a crate block or `/crate preview <crate>`) displaying exact % drop chances
- **World crate blocks** (`/crate setblock <crate>` / `/crate delblock`) protected from breaking, pistons, and explosions
- **Daily Streak Rewards (`/daily`) & PlaceholderAPI:** 7-day cycle with cash, virtual keys, and items + optional PlaceholderAPI (`%simplecrates_keys_<crate>%`, `%simplecrates_daily_streak%`, `%simplecrates_daily_ready%`)

## Requirements
- Paper / Purpur `1.21.4 – 26.3`, Java 21+ (compiled against Paper `1.21.4` API as Java 21 bytecode; verified live on Paper `26.3`)
- Optional: Vault / VaultUnlocked + an economy plugin (e.g. `SimpleEconomy`) for cash rewards

## Commands
| Command | Description | Permission |
|---|---|---|
| `/crate list` | List all configured crates | `simplecrates.use` |
| `/crate keys [player]` | Show virtual crate keys | `simplecrates.use` / `simplecrates.admin` |
| `/crate preview <crate>` | Open reward preview GUI with % chances | `simplecrates.use` |
| `/crate open <crate>` | Open crate using physical or virtual key | `simplecrates.use` |
| `/crate givekey <player> <crate> [amount] [physical\|virtual]` | Give physical or virtual keys | `simplecrates.admin` |
| `/crate setblock <crate>` | Bind the block you look at to a crate | `simplecrates.admin` |
| `/crate delblock` | Remove crate binding from target block | `simplecrates.admin` |
| `/crate reload` | Reload `config.yml` and `messages.yml` | `simplecrates.admin` |
| `/daily` | Claim your daily streak reward | `simplecrates.daily` |

## Permissions
| Permission | Default | Description |
|---|---|---|
| `simplecrates.use` | everyone | List, preview, check keys, open crates |
| `simplecrates.daily` | everyone | Claim `/daily` streak rewards |
| `simplecrates.admin` | op | All admin commands (`givekey`, `setblock`, `delblock`, `reload`) |

## Configuration example (`config.yml`)
```yaml
animation:
  enabled: true
  spin-steps: 18
  spin-sound: "block.note_block.hat"
  win-sound: "entity.player.levelup"

crates:
  vote:
    display-name: "&a&lVote Crate"
    key:
      material: TRIPWIRE_HOOK
      name: "&a&lVote Key"
    rewards:
      diamond_pack:
        display-name: "&b6x Diamond"
        material: DIAMOND
        amount: 6
        weight: 12.0
        broadcast: true
      cash_small:
        display-name: "&a$250 Cash Prize"
        material: EMERALD
        amount: 1
        money: 250.0
        give-item: false
        weight: 20.0
```

## Building
```bash
./gradlew clean build
```
Output: `build/libs/SimpleCrates-1.0.0.jar`
