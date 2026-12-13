# DailyQuests

Daily & weekly **Quest Board GUI** plugin for **Paper / Purpur `1.21.4 – 26.3`** (Java 21+) with automatic UTC daily/weekly rotation, placed-block anti-farm protection, SQLite storage, lifetime leaderboard, and Vault rewards.

## Features
- **Interactive Quest Board GUI (`/quests`)** displaying active Daily and Weekly quests with visual progress bars and click-to-claim / click-to-deliver actions
- **5 Quest Types:** `BLOCK_BREAK`, `MOB_KILL`, `CRAFT` (exploit-safe shift-click/full-inventory calculation), `FISH`, and `COLLECT` (meta-safe item turn-in that never consumes custom/enchanted items or PDC keys)
- **Anti-farm protection:** blocks placed by players (and pushed by pistons) are tracked in memory so place-and-break loops never count toward mining quests
- **RAM-cached async SQLite WAL:** daily (`D-YYYY-MM-DD`) and ISO weekly (`W-YYYY-WW`) auto-rotation with zero main-thread DB I/O during gameplay
- **Atomic double-claim protection:** atomic claim guard ensures rewards can never be claimed twice
- **Rewards & PlaceholderAPI:** Vault cash (`SimpleEconomy`), item stacks, console commands, `/quests top` leaderboard, and optional PlaceholderAPI (`%dailyquests_completed%`, `%dailyquests_progress_<id>%`, `%dailyquests_goal_<id>%`)

## Requirements
- Paper / Purpur `1.21.4 – 26.3`, Java 21+ (compiled against Paper `1.21.4` API as Java 21 bytecode; verified live on Paper `26.3`)
- Optional: Vault / VaultUnlocked + an economy plugin (e.g. `SimpleEconomy`)

## Commands
| Command | Description | Permission |
|---|---|---|
| `/quests` (aliases `/quest`, `/dq`) | Open the Quest Board GUI | `dailyquests.use` |
| `/quests list` | List quests and progress in chat/console | `dailyquests.use` |
| `/quests top` | Show top quest completers leaderboard | `dailyquests.use` |
| `/quests reset <player> [questId\|all]` | Reset player progress | `dailyquests.admin` |
| `/quests addprogress <player> <questId> <amount>` | Add quest progress manually | `dailyquests.admin` |
| `/quests reload` | Reload `config.yml` and `messages.yml` | `dailyquests.admin` |

## Permissions
| Permission | Default | Description |
|---|---|---|
| `dailyquests.use` | everyone | Open `/quests`, view list/top, claim rewards |
| `dailyquests.admin` | op | Admin management & reload |

## Configuration example (`config.yml`)
```yaml
quests:
  daily_miner:
    period: DAILY
    type: BLOCK_BREAK
    target: STONE
    goal: 64
    icon: IRON_PICKAXE
    display-name: "&aDaily Miner"
    description: "Mine 64 Stone blocks."
    reward-money: 200.0
    reward-items:
      - material: IRON_INGOT
        amount: 8
```

## Building
```bash
./gradlew clean build
```
Output: `build/libs/DailyQuests-1.0.0.jar`
