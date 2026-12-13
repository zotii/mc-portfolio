"""Tests for BotConfig environment parsing and validation."""

from __future__ import annotations

from pathlib import Path

import pytest

from bot.config import BotConfig


def test_config_loads_and_validates_fields(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    env_file = tmp_path / ".env"
    env_file.write_text(
        "\n".join(
            [
                "DISCORD_TOKEN=dummy_test_value",
                "GUILD_ID=1234567890",
                "MC_HOST=play.example.com",
                "MC_PORT=25570",
                "CURRENCY_SYMBOL=€",
            ]
        ),
        encoding="utf-8",
    )
    for key in ("DISCORD_TOKEN", "GUILD_ID", "MC_HOST", "MC_PORT", "CURRENCY_SYMBOL", "STAFF_ROLE_ID", "TICKET_CATEGORY_ID"):
        monkeypatch.delenv(key, raising=False)

    cfg = BotConfig.from_env(env_file)
    assert cfg.discord_token == "dummy_test_value"
    assert cfg.guild_id == 1234567890
    assert cfg.mc_host == "play.example.com"
    assert cfg.mc_port == 25570
    assert cfg.currency_symbol == "€"
    assert cfg.staff_role_id is None


def test_config_rejects_invalid_port_and_ids(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("MC_PORT", "70000")
    with pytest.raises(ValueError, match="MC_PORT"):
        BotConfig.from_env()

    monkeypatch.setenv("MC_PORT", "25565")
    monkeypatch.setenv("GUILD_ID", "not_a_number")
    with pytest.raises(ValueError, match="GUILD_ID"):
        BotConfig.from_env()


def test_bot_constructs_and_registers_slash_commands(tmp_path: Path) -> None:
    from bot.discord_app import DiscordBridgeBot

    cfg = BotConfig(
        discord_token="dummy",
        guild_id=None,
        mc_host="127.0.0.1",
        mc_port=25565,
        economy_db_path=tmp_path / "economy.db",
        auction_db_path=tmp_path / "auction.db",
        bridge_db_path=tmp_path / "bridge.db",
        staff_role_id=None,
        ticket_category_id=None,
        currency_symbol="$",
    )
    bot = DiscordBridgeBot(cfg)
    bot._register_slash_commands()
    cmd_names = {cmd.name for cmd in bot.tree.get_commands()}
    assert cmd_names == {"status", "baltop", "balance", "ahstats", "link", "unlink", "adminlink", "ticketpanel"}
