# SimpleAuction

Player **Auction House (`/ah`)** plugin for **Paper / Purpur `1.21.4 – 26.3`** (Java 21+) with full binary `ItemStack` serialization in SQLite, atomic anti-dupe purchasing, paginated/sortable GUI, confirmation screen, listing & sales taxes, per-rank listing limits, and an Expired/Claim Bin.

## Features
- **Full `ItemStack` fidelity & async SQLite:** stores items via Paper's `serializeAsBytes()` / `deserializeBytes()` in a RAM-cached, single-writer async SQLite WAL store (`auction.db`, zero main-thread DB I/O) — preserves enchants, lore, trims, durability, shulker contents, and PDC tags, with corrupt-BLOB safety
- **Atomic anti-dupe purchasing:** atomic in-RAM claim + async SQLite persistence guarantees only one buyer can ever buy a listing, even under simultaneous clicks; rolls back and refunds cleanly if Vault withdraw or seller deposit fails
- **Paginated, sortable & searchable GUI (`/ah`, `/ah search <query>`):** 45 items per page with Previous/Next navigation, Sort toggle (Newest / Lowest Price / Highest Price), and keyword filtering by material, custom name, or seller
- **Purchase Confirmation GUI:** 27-slot Confirm/Cancel dialog prevents accidental buys
- **My Listings & Paginated Claim Bin (`/ah listings`, `/ah expired`):** cancel your own listings (admin cancels always route safely to the seller's Claim Bin) or recover expired/overflow items safely
- **Economy controls & PlaceholderAPI:** configurable min/max price, listing fee %, sales tax %, material blacklist, per-rank listing limits (`simpleauction.limit.<N>`), and optional PlaceholderAPI (`%simpleauction_active%`, `%simpleauction_my_listings%`, `%simpleauction_claim_bin%`)

## Requirements
- Paper / Purpur `1.21.4 – 26.3`, Java 21+ (compiled against Paper `1.21.4` API as Java 21 bytecode; verified live on Paper `26.3`)
- Vault / VaultUnlocked + an economy plugin (e.g. `SimpleEconomy`)

## Commands
| Command | Description | Permission |
|---|---|---|
| `/ah` (aliases `/auction`, `/auctionhouse`) | Open the paginated Auction House GUI | `simpleauction.use` |
| `/ah sell <price>` | List the item in your main hand | `simpleauction.sell` |
| `/ah search <query>` | Filter active listings by material, custom name, or seller | `simpleauction.use` |
| `/ah listings` | Manage and cancel your active listings | `simpleauction.use` |
| `/ah expired` | Open your Claim Bin (expired/overflow items) | `simpleauction.use` |
| `/ah stats` | Show active listing and claim bin counts | `simpleauction.use` |
| `/ah reload` | Reload `config.yml` and `messages.yml` | `simpleauction.admin` |

## Permissions
| Permission | Default | Description |
|---|---|---|
| `simpleauction.use` | everyone | Browse, buy, view own listings & claim bin |
| `simpleauction.sell` | everyone | Create listings with `/ah sell` |
| `simpleauction.limit.<N>` | – | Override max simultaneous listings (e.g. `simpleauction.limit.15`) |
| `simpleauction.admin` | op | Reload config and cancel any listing |

## Configuration example (`config.yml`)
```yaml
auction:
  min-price: 1.0
  max-price: 10000000.0
  listing-duration-hours: 48
  listing-tax-percent: 2.0
  sales-tax-percent: 5.0
  default-max-listings: 5
  blacklisted-materials:
    - BEDROCK
    - BARRIER
```

## Building
```bash
./gradlew clean build
```
Output: `build/libs/SimpleAuction-1.0.0.jar`
