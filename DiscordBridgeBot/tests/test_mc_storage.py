"""Tests for read-only EconomyReader and AuctionReader matching Paper WAL schemas."""

from __future__ import annotations

import sqlite3
from pathlib import Path

from bot.mc_storage import AuctionReader, EconomyReader, format_cents


def _seed_economy_db(db_path: Path) -> None:
    conn = sqlite3.connect(db_path)
    try:
        with conn:
            conn.execute(
                """
                CREATE TABLE balances (
                    uuid TEXT PRIMARY KEY,
                    username TEXT NOT NULL,
                    balance_cents INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL
                );
                """
            )
            conn.executemany(
                "INSERT INTO balances (uuid, username, balance_cents, updated_at) VALUES (?, ?, ?, ?);",
                [
                    ("u1", "BeastsT", 250050, 1000),
                    ("u2", "Alice", 100000, 1100),
                    ("u3", "Bob", 5000, 1200),
                ],
            )
    finally:
        conn.close()


def _seed_auction_db(db_path: Path, now_ms: int) -> None:
    conn = sqlite3.connect(db_path)
    try:
        with conn:
            conn.execute(
                """
                CREATE TABLE listings (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    seller_uuid TEXT NOT NULL,
                    seller_name TEXT NOT NULL,
                    price_cents INTEGER NOT NULL,
                    item_blob BLOB NOT NULL,
                    created_ms INTEGER NOT NULL,
                    expires_ms INTEGER NOT NULL,
                    status TEXT NOT NULL DEFAULT 'ACTIVE'
                );
                """
            )
            conn.executemany(
                """
                INSERT INTO listings (seller_uuid, seller_name, price_cents, item_blob, created_ms, expires_ms, status)
                VALUES (?, ?, ?, ?, ?, ?, ?);
                """,
                [
                    ("u1", "BeastsT", 15000, b"\x01\x02", now_ms - 500, now_ms + 60_000, "ACTIVE"),
                    ("u2", "Alice", 5000, b"\x03\x04", now_ms - 100, now_ms + 60_000, "ACTIVE"),
                    ("u3", "Bob", 99999, b"\x05", now_ms - 200, now_ms + 60_000, "SOLD"),
                    ("u4", "Charlie", 88888, b"\x06", now_ms - 300, now_ms - 1, "ACTIVE"),  # expired
                ],
            )
    finally:
        conn.close()


def test_format_cents() -> None:
    assert format_cents(0) == "$0.00"
    assert format_cents(250050) == "$2,500.50"
    assert format_cents(-50) == "-$0.50"
    assert format_cents(123456789, symbol="€") == "€1,234,567.89"


def test_economy_reader_queries_and_missing_file(tmp_path: Path) -> None:
    missing = EconomyReader(tmp_path / "missing.db")
    assert missing.get_balance("BeastsT") is None
    assert missing.get_baltop() == []
    assert missing.get_economy_summary().account_count == 0

    db_path = tmp_path / "economy.db"
    _seed_economy_db(db_path)
    reader = EconomyReader(db_path)

    rec = reader.get_balance("beastst")
    assert rec is not None
    assert rec.username == "BeastsT"
    assert rec.balance_cents == 250050

    top2 = reader.get_baltop(limit=2)
    assert [r.username for r in top2] == ["BeastsT", "Alice"]
    assert reader.get_baltop(limit=100) and len(reader.get_baltop(limit=100)) == 3

    summary = reader.get_economy_summary()
    assert summary.account_count == 3
    assert summary.total_cents == 355050


def test_auction_reader_filters_active_and_unexpired(tmp_path: Path) -> None:
    missing = AuctionReader(tmp_path / "missing_ah.db")
    assert missing.get_active_stats(now_ms=1000).active_count == 0
    assert missing.get_recent_listings(now_ms=1000) == []

    now_ms = 1_000_000
    db_path = tmp_path / "auction.db"
    _seed_auction_db(db_path, now_ms)
    reader = AuctionReader(db_path)

    stats = reader.get_active_stats(now_ms=now_ms)
    assert stats.active_count == 2
    assert stats.total_value_cents == 20000

    recent = reader.get_recent_listings(limit=5, now_ms=now_ms)
    assert [r.seller_name for r in recent] == ["Alice", "BeastsT"]
