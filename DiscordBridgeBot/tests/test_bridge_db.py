"""Tests for BridgeDatabase links, ticket lifecycle, persistence, and transcripts."""

from __future__ import annotations

from pathlib import Path

import pytest

from bot.bridge_db import BridgeDatabase, format_transcript


def test_link_codes_expiry_and_admin_set_unlink(tmp_path: Path) -> None:
    db = BridgeDatabase(tmp_path / "bridge.db")
    db.init()

    code = db.create_link_code(discord_id=101, mc_username="BeastsT", ttl_seconds=120, now=1000)
    assert len(code) == 6

    # Wrong user or expired fails
    assert db.redeem_link_code(code, "SomeoneElse", now=1050) is None
    assert db.redeem_link_code(code, "BeastsT", now=1200) is None

    # Valid code redeems cleanly (case-insensitive code/username)
    fresh = db.create_link_code(discord_id=101, mc_username="BeastsT", ttl_seconds=120, now=1300)
    assert db.redeem_link_code(fresh.lower(), "beastst", now=1350) == 101
    assert db.get_link(101) == "beastst"

    # Re-opening DB persists link
    reopened = BridgeDatabase(tmp_path / "bridge.db")
    assert reopened.get_link(101) == "beastst"

    reopened.set_link(101, "zotii", now=1400)
    assert reopened.get_link(101) == "zotii"
    assert reopened.unlink(101) is True
    assert reopened.unlink(101) is False
    assert reopened.get_link(101) is None


def test_ticket_lifecycle_duplicate_guard_and_reopen(tmp_path: Path) -> None:
    db_file = tmp_path / "bridge.db"
    db = BridgeDatabase(db_file)
    db.init()

    t1 = db.open_ticket(guild_id=10, channel_id=5001, owner_discord_id=42, topic="Shop Bug", now=2000)
    assert t1.ticket_id == 1
    assert t1.status == "OPEN"
    assert db.count_open_tickets(10, 42) == 1

    # Duplicate open ticket for same user in same guild is blocked
    with pytest.raises(ValueError, match="already has an open ticket"):
        db.open_ticket(guild_id=10, channel_id=5002, owner_discord_id=42, topic="Second", now=2005)

    # Reopen from disk
    reopened = BridgeDatabase(db_file)
    fetched = reopened.get_open_ticket_by_channel(5001)
    assert fetched is not None
    assert fetched.topic == "Shop Bug"

    assert reopened.close_ticket(5001, now=2100) is True
    assert reopened.close_ticket(5001, now=2105) is False
    assert reopened.get_open_ticket_by_channel(5001) is None
    assert reopened.count_open_tickets(10, 42) == 0

    # User can open a new ticket after closing the previous one
    t2 = reopened.open_ticket(guild_id=10, channel_id=5003, owner_discord_id=42, topic="Follow-up", now=2200)
    assert t2.ticket_id == 2


def test_format_transcript() -> None:
    text = format_transcript(
        ticket_id=7,
        channel_name="ticket-beastst",
        messages=[
            ("2026-12-13T22:00:00Z", "BeastsT", "Need help with /ah"),
            ("2026-12-13T22:01:00Z", "StaffBot", ""),
        ],
    )
    assert "Ticket #7 — #ticket-beastst" in text
    assert "[2026-12-13T22:00:00Z] BeastsT: Need help with /ah" in text
    assert "[attachment/embed]" in text
