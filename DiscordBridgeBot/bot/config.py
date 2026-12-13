"""Environment-driven configuration for DiscordBridgeBot."""

from __future__ import annotations

import os
from dataclasses import dataclass
from pathlib import Path
from typing import Optional

from dotenv import load_dotenv


def _parse_optional_int(raw: Optional[str], field_name: str) -> Optional[int]:
    if raw is None:
        return None
    stripped = raw.strip()
    if not stripped:
        return None
    try:
        value = int(stripped)
    except ValueError as exc:
        raise ValueError(f"{field_name} must be an integer, got: {raw!r}") from exc
    if value <= 0:
        raise ValueError(f"{field_name} must be a positive Discord snowflake ID, got: {value}")
    return value


def _parse_port(raw: Optional[str], default: int = 25565) -> int:
    if raw is None or not raw.strip():
        return default
    try:
        port = int(raw.strip())
    except ValueError as exc:
        raise ValueError(f"MC_PORT must be an integer, got: {raw!r}") from exc
    if not (1 <= port <= 65535):
        raise ValueError(f"MC_PORT must be between 1 and 65535, got: {port}")
    return port


@dataclass(frozen=True, slots=True)
class BotConfig:
    """Immutable runtime settings loaded from .env / environment variables."""

    discord_token: str
    guild_id: Optional[int]
    mc_host: str
    mc_port: int
    economy_db_path: Path
    auction_db_path: Path
    bridge_db_path: Path
    staff_role_id: Optional[int]
    ticket_category_id: Optional[int]
    currency_symbol: str

    @classmethod
    def from_env(cls, env_path: Optional[Path] = None) -> "BotConfig":
        """Load configuration from an optional .env file and OS environment variables."""
        if env_path is not None:
            load_dotenv(dotenv_path=env_path, override=False)
        else:
            load_dotenv(override=False)

        token = os.getenv("DISCORD_TOKEN", "").strip()
        mc_host = os.getenv("MC_HOST", "127.0.0.1").strip() or "127.0.0.1"
        mc_port = _parse_port(os.getenv("MC_PORT"), default=25565)

        economy_db = Path(os.getenv("ECONOMY_DB_PATH", "../test-server/plugins/SimpleEconomy/economy.db").strip())
        auction_db = Path(os.getenv("AUCTION_DB_PATH", "../test-server/plugins/SimpleAuction/auction.db").strip())
        bridge_db = Path(os.getenv("BRIDGE_DB_PATH", "data/bridge.db").strip())

        currency = os.getenv("CURRENCY_SYMBOL", "$").strip() or "$"

        return cls(
            discord_token=token,
            guild_id=_parse_optional_int(os.getenv("GUILD_ID"), "GUILD_ID"),
            mc_host=mc_host,
            mc_port=mc_port,
            economy_db_path=economy_db,
            auction_db_path=auction_db,
            bridge_db_path=bridge_db,
            staff_role_id=_parse_optional_int(os.getenv("STAFF_ROLE_ID"), "STAFF_ROLE_ID"),
            ticket_category_id=_parse_optional_int(os.getenv("TICKET_CATEGORY_ID"), "TICKET_CATEGORY_ID"),
            currency_symbol=currency,
        )
