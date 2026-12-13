# DiscordBridgeBot

Lightweight **Minecraft Paper ↔ Discord Companion Bot** built in Python (`discord.py`) that integrates directly with **SimpleEconomy** and **SimpleAuction** via read-only SQLite WAL snapshots — plus live Server List Ping status, account linking, and persistent support tickets.

Built to pair seamlessly with the 6-plugin Java suite in this repository for **Plugin + Discord Bot server bundles**.

---

## Features

- **Live Minecraft Server Status (`/status`):** Pure-Python `asyncio` Server List Ping (SLP 1.7+ / 1.21+ / 26.3) displaying online/offline state, player count (`online / max`), Paper version, latency, and stripped MOTD.
- **Economy & Auction Integration (`/baltop`, `/balance`, `/ahstats`):** Reads `SimpleEconomy/economy.db` and `SimpleAuction/auction.db` in strict SQLite read-only URI mode (`?mode=ro`) — zero main-thread lag and zero DB lock risk on your Paper server.
- **Discord ↔ Minecraft Account Linking (`/link`, `/unlink`, `/adminlink`):** Generates verification codes and persists links in SQLite WAL (`data/bridge.db`).
- **Persistent Support Tickets (`/ticketpanel`):** Button-driven private ticket channels (`timeout=None` persistent views survive restarts), one-open-ticket-per-user protection, staff role overwrites, and automatic `.txt` transcript export on close.

---

## Slash Commands

| Command | Description | Access |
|---|---|---|
| `/status` | Show live Minecraft server status, player count, ping, and MOTD | Everyone |
| `/baltop [limit]` | Show richest players from `SimpleEconomy` (`1–25`) | Everyone |
| `/balance [player]` | Check your linked MC balance or another player's balance | Everyone |
| `/ahstats` | Show active `SimpleAuction` listing count, total value, and newest entries | Everyone |
| `/link <mc_username>` | Link your Discord account to a Minecraft username and generate a code | Everyone |
| `/unlink` | Remove your Discord ↔ Minecraft link | Everyone |
| `/adminlink <member> <mc_username>` | Manually link a member to a Minecraft username | `Manage Server` |
| `/ticketpanel [title]` | Post a persistent Support Ticket panel with Open/Close buttons | `Manage Channels` |

---

## Setup & Local Run

```bash
cd DiscordBridgeBot
python -m venv .venv
# Windows: .venv\Scripts\activate
# Linux/macOS: source .venv/bin/activate
pip install -r requirements.txt

cp .env.example .env
# Edit .env and set DISCORD_TOKEN=..., ECONOMY_DB_PATH=..., AUCTION_DB_PATH=...
python main.py
```

### Environment Variables (`.env.example`)
- `DISCORD_TOKEN` — Bot token from the Discord Developer Portal (never commit `.env`).
- `GUILD_ID` — Optional Discord server ID for instant guild slash-command sync.
- `MC_HOST` / `MC_PORT` — Target Paper/Purpur server address (default `127.0.0.1:25565`).
- `ECONOMY_DB_PATH` — Path to `SimpleEconomy/economy.db`.
- `AUCTION_DB_PATH` — Path to `SimpleAuction/auction.db`.
- `BRIDGE_DB_PATH` — Path to bot persistence DB (default `data/bridge.db`).
- `STAFF_ROLE_ID` / `TICKET_CATEGORY_ID` — Optional staff role and category for ticket channels.
- `CURRENCY_SYMBOL` — Display symbol for formatted integer cents (default `$`).

---

## Running Tests

```bash
pytest -v
```

Includes automated tests covering VarInt encoding/decoding, live mock SLP server queries, offline/timeout safety, read-only SQLite queries for `SimpleEconomy` and `SimpleAuction`, link code expiry/redemption, duplicate ticket protection, and transcript formatting.

---

## Linux VPS Deployment (systemd)

```ini
[Unit]
Description=DiscordBridgeBot (Minecraft Paper Companion)
After=network.target

[Service]
Type=simple
WorkingDirectory=/opt/discord-bridge-bot
ExecStart=/opt/discord-bridge-bot/.venv/bin/python main.py
Restart=always
RestartSec=5

[Install]
WantedBy=multi-user.target
```

---

## Custom Paper Plugin + Discord Bot Bundles

Looking for a custom **Paper/Purpur plugin + Discord companion bot** (ticket systems, verification, live server status, Tebex/store logs, or economy sync)?
- **Discord:** `trr144` (`BeastsT`)
- **Portfolio:** https://github.com/zotii/mc-portfolio
