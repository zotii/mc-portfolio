# ShopGUI

Configurable, category-based **GUI shop** for **Paper / Purpur `1.21.4 – 26.3`** (Java 21+). Players open `/shop`, pick a category, and buy (left-click) or sell (right-click) items. Payments go through **Vault**, so it works with SimpleEconomy or any other Vault economy.

## Features
- Main menu with categories → category menu with items → back button
- Everything (titles, sizes, slots, icons, items, amounts, prices, lore) configured in `config.yml`
- Buy with left-click, sell with right-click (`-1` disables buy or sell for an item)
- Per-category permissions
- Safe transactions: money is refunded if the item does not fit; items are restored if a deposit fails
- Exploit protection: all clicks/drags in shop inventories are cancelled (no item stealing, shift-click, drag)
- Config validation on load (invalid slots, materials, sizes, sell>buy arbitrage are reported)
- `/shop reload` without restart
- Colored messages in `messages.yml` (`&` codes, `&#RRGGBB`, MiniMessage)

## Requirements
- Paper / Purpur `1.21.4 – 26.3`, Java 21+ (compiled against Paper `1.21.4` API as Java 21 bytecode; verified live on Paper `26.3`)
- Vault/VaultUnlocked + an economy plugin (e.g. SimpleEconomy)

## Commands
| Command | Description | Permission |
|---|---|---|
| `/shop` | Open the shop | `shopgui.use` |
| `/shop reload` | Reload `config.yml` and `messages.yml` | `shopgui.admin` |

## Permissions
| Permission | Default | Description |
|---|---|---|
| `shopgui.use` | everyone | Open and use the shop |
| `shopgui.admin` | op | Reload the plugin |
| *(custom)* | – | Optional per-category `permission:` from config |

## Configuration example (`config.yml`)
```yaml
gui:
  main-title: "&6&lServer Shop"
  main-size: 27
  filler:
    enabled: true
    material: GRAY_STAINED_GLASS_PANE
    name: " "
  back-button:
    material: ARROW
    name: "&c&lBack"
categories:
  blocks:
    name: "&a&lBuilding Blocks"
    icon: GRASS_BLOCK
    slot: 10
    permission: ""          # empty = everyone
    title: "&8Shop &7> &aBlocks"
    size: 27
    back-slot: 22
    items:
      oak_log:
        material: OAK_LOG
        amount: 16
        slot: 10
        buy-price: 32.0
        sell-price: 8.0     # -1 = cannot sell
        name: "&eOak Log"
        lore:
          - "&7Sturdy timber for building."
```

## Building
```
gradlew.bat clean build
```
Output: `build/libs/ShopGUI-1.0.0.jar`
