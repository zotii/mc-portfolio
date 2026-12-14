# Minecraft Paper Plugin Portfolio (`mc-portfolio`)

A production-ready suite of **7 lightweight, SQLite + Vault integrated Java 21+ plugins** built for **Paper / Purpur `1.21.4 – 26.3`** plus a **Python Discord companion bot** — engineered for SMP, Economy, Skyblock, Prison, and PvP/War servers.

Zero NMS hacks. Zero floating-point currency drift. Atomic anti-dupe guarantees. Every plugin ships with automated JUnit 6 + MockBukkit tests and live Paper `26.3` restart-persistence verification.

---

## Plugin Suite Overview

| Plugin | Category | Storage | Key Highlights | Automated Tests |
|---|---|---|---|---|
| [**SimpleCrates**](./SimpleCrates/README.md) | Monetization / Crates & Daily | Async SQLite (WAL) + YAML | Unforgeable PDC keys (place/craft-blocked), RAM-cached async virtual keys, 27-slot animated spin GUI, enchanted/lore rewards, % preview GUI, explosion/piston-proof crate blocks, 7-day `/daily` streak, PlaceholderAPI | 8/8 PASS |
| [**DailyQuests**](./DailyQuests/README.md) | Retention / Progression | Async SQLite (WAL) | Interactive `/quests` Daily & Weekly GUI board, 5 quest types (`BLOCK_BREAK`, `MOB_KILL`, `CRAFT`, `FISH`, `COLLECT`), RAM-cached async SQLite (zero main-thread DB I/O), placed-block + piston anti-farm, meta-safe `COLLECT`, auto UTC/ISO rotation, `/quests top`, PlaceholderAPI | 6/6 PASS |
| [**SimpleAuction**](./SimpleAuction/README.md) | Player Economy / Market | Async SQLite (WAL) | `/ah` paginated, sortable & searchable (`/ah search`) market, RAM-cached async SQLite (zero main-thread DB I/O), full binary `ItemStack` BLOB serialization (corrupt-BLOB safe), atomic anti-dupe + seller-deposit rollback, confirm dialog, taxes, per-rank limits, paginated Claim Bin (`/ah expired`), async expiry sweeper, PlaceholderAPI | 5/5 PASS |
| [**ShopGUI**](./ShopGUI/README.md) | Server Economy / Shop | YAML + Vault | `/shop` multi-category GUI with hidden filler tooltips & attributes, buy/sell with proportional refund & rollback safety, full click/drag exploit blocking, `/shop reload` | 26/26 PASS |
| [**SimpleEconomy**](./SimpleEconomy/README.md) | Core Economy | Async SQLite (WAL) | Integer-cent (`long`) balances, async single-writer thread, Vault provider, `/balance`, `/baltop`, `/pay`, `/eco give\|take\|set`, shutdown write-barrier, PlaceholderAPI | 16/16 PASS |
| [**CapturePoints**](./CapturePoints/README.md) | PvP / War Events | YAML | `/cp create`, 3-state capture engine (Capture / Neutralize / Contested), BossBar progress, sounds, periodic team scoring, `/cp top` | 24/24 PASS |
| [**SimpleBounties**](./SimpleBounties/README.md) | PvP / Economy Sink | Async SQLite (WAL) | `/bounty` 54-slot GUI board with Player Heads & sort toggle, stacked bounties, creation/claim taxes, atomic kill claim + rollback, same-IP anti-farm, victim head drops, `/bounty top`, PlaceholderAPI | 10/10 PASS |
| [**DiscordBridgeBot**](./DiscordBridgeBot/README.md) | MC ↔ Discord Bot | Python + Read-Only SQLite | Live SLP `/status`, read-only `/baltop` & `/balance` (`SimpleEconomy`) + `/ahstats` (`SimpleAuction`), `/link` verification, persistent `/ticketpanel` with `.txt` transcripts | 14/14 PASS |

**Total Automated Coverage:** **95/95** JUnit 6 + MockBukkit Java tests + **14/14** `pytest` Python tests (**DiscordBridgeBot**) + **56/56** live headless Paper `26.3` E2E checks + two-pass 8-plugin live boot & restart persistence verification (**0 `ERROR` / `FATAL` / stacktraces**).

---

## Live In-Game Demos (Recorded on Paper `26.3`)

### SimpleCrates — Animated Roulette Spin & Unforgeable PDC Keys
![SimpleCrates Live Demo](./demo/media/demo_simplecrates.gif)

### DailyQuests — Daily & Weekly Quest Board GUI
![DailyQuests Live Demo](./demo/media/demo_dailyquests.gif)

### ShopGUI + SimpleEconomy — Multi-Category Vault Shop
![ShopGUI Live Demo](./demo/media/demo_shopgui.gif)

### SimpleAuction — `/ah` Player Market with Enchantment Preservation & Claim Bin
![SimpleAuction Live Demo](./demo/media/demo_simpleauction.gif)

### CapturePoints — Live PvP Zone Capture with BossBar Progress
![CapturePoints Live Demo](./demo/media/demo_capturepoints.gif)

> High-resolution 720p MP4 versions for BuiltByBit / Discord / client previews are available in [`demo/media/`](./demo/media/).

---

## Tech Stack & Engineering Standards

- **Target Platform:** Paper / Purpur `1.21.4 – 26.3` (`api-version: '1.21'`, compiled strictly against Paper `1.21.4` API as Java 21 bytecode; verified live on Paper `26.3`), Gradle `9.9.3` (Kotlin DSL)
- **Economy Bridge:** Vault / VaultUnlocked `2.20`
- **Persistence:** SQLite WAL mode with integer-cent currency arithmetic and atomic SQL guards (`WHERE claimed = 0`, `WHERE status = 'ACTIVE'`)
- **Messaging:** Adventure API (`MiniMessage` + `&` / `&#RRGGBB` hex codes) with injection-safe placeholder substitution
- **Anti-Dupe & Safety:** Unconditional GUI click/drag cancellation, PDC key tagging, pre-rolled spin winners with `AtomicBoolean` single-grant guards, Claim Bin fallback on full inventory

---

## Quick Build

Each plugin is an independent Gradle project with its own wrapper:
```bash
cd SimpleCrates
./gradlew clean build
# Artifact: SimpleCrates/build/libs/SimpleCrates-1.0.0.jar
```

---

## Custom Plugin Commissions

Looking for a custom **Paper / Purpur `1.21.4 – 26.3`** plugin or **MC ↔ Discord companion bot bundle** — GUIs, async SQLite/MySQL systems, Vault economies, PlaceholderAPI hooks, crates, quests, tickets, or PvP events?
- Clean, maintainable Java 21+ source code with automated JUnit + MockBukkit tests and English documentation
- Verified live on a Paper `26.3` server before delivery (zero console errors)
- Transparent fixed pricing — **pay only after testing a live demo on my test server** (for commissions under `$100`)

### Contact
- **Discord:** `trr144` (`BeastsT`)
- **BuiltByBit / SpigotMC:** DM directly with your feature list, Paper version, and budget

## License
Released under the [MIT License](./LICENSE).
