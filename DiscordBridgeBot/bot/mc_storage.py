"""Read-only SQLite readers matching SimpleEconomy and SimpleAuction WAL schemas."""

from __future__ import annotations

import sqlite3
import time
from dataclasses import dataclass
from pathlib import Path
from typing import Optional


def format_cents(cents: int, symbol: str = "$") -> str:
    """Format an integer-cent amount without floating-point rounding drift."""
    sign = "-" if cents < 0 else ""
    abs_cents = abs(cents)
    whole, frac = divmod(abs_cents, 100)
    return f"{sign}{symbol}{whole:,}.{frac:02d}"


def _open_readonly(db_path: Path) -> Optional[sqlite3.Connection]:
    if not db_path.exists() or not db_path.is_file():
        return None
    uri = f"{db_path.resolve().as_uri()}?mode=ro"
    return sqlite3.connect(uri, uri=True, timeout=2.0)


@dataclass(frozen=True, slots=True)
class AccountRecord:
    """Player economy snapshot from SimpleEconomy's balances table."""

    uuid: str
    username: str
    balance_cents: int
    updated_at: int


@dataclass(frozen=True, slots=True)
class EconomySummary:
    """Aggregate server economy stats."""

    account_count: int
    total_cents: int


@dataclass(frozen=True, slots=True)
class AuctionStats:
    """Aggregate active auction house stats."""

    active_count: int
    total_value_cents: int


@dataclass(frozen=True, slots=True)
class AuctionRow:
    """Single active auction listing metadata (without parsing Paper binary ItemStack BLOBs)."""

    listing_id: int
    seller_name: str
    price_cents: int
    created_ms: int
    expires_ms: int


class EconomyReader:
    """Non-blocking read-only SQLite reader for SimpleEconomy (economy.db)."""

    def __init__(self, db_path: Path) -> None:
        self.db_path = db_path

    def get_balance(self, username: str) -> Optional[AccountRecord]:
        """Look up a player's latest balance record case-insensitively."""
        cleaned = username.strip()
        if not cleaned:
            return None
        conn = _open_readonly(self.db_path)
        if conn is None:
            return None
        try:
            row = conn.execute(
                """
                SELECT uuid, username, balance_cents, updated_at
                FROM balances
                WHERE LOWER(username) = LOWER(?)
                ORDER BY updated_at DESC
                LIMIT 1;
                """,
                (cleaned,),
            ).fetchone()
            if row is None:
                return None
            return AccountRecord(
                uuid=str(row[0]),
                username=str(row[1]),
                balance_cents=int(row[2]),
                updated_at=int(row[3]),
            )
        except sqlite3.Error:
            return None
        finally:
            conn.close()

    def get_baltop(self, limit: int = 10) -> list[AccountRecord]:
        """Return the top balances ordered descending (limit clamped to 1..25)."""
        safe_limit = max(1, min(limit, 25))
        conn = _open_readonly(self.db_path)
        if conn is None:
            return []
        try:
            rows = conn.execute(
                """
                SELECT uuid, username, balance_cents, updated_at
                FROM balances
                ORDER BY balance_cents DESC, username ASC
                LIMIT ?;
                """,
                (safe_limit,),
            ).fetchall()
            return [
                AccountRecord(
                    uuid=str(r[0]),
                    username=str(r[1]),
                    balance_cents=int(r[2]),
                    updated_at=int(r[3]),
                )
                for r in rows
            ]
        except sqlite3.Error:
            return []
        finally:
            conn.close()

    def get_economy_summary(self) -> EconomySummary:
        """Return total number of accounts and total circulating money in cents."""
        conn = _open_readonly(self.db_path)
        if conn is None:
            return EconomySummary(account_count=0, total_cents=0)
        try:
            row = conn.execute(
                "SELECT COUNT(*), COALESCE(SUM(balance_cents), 0) FROM balances;"
            ).fetchone()
            if row is None:
                return EconomySummary(account_count=0, total_cents=0)
            return EconomySummary(account_count=int(row[0]), total_cents=int(row[1]))
        except sqlite3.Error:
            return EconomySummary(account_count=0, total_cents=0)
        finally:
            conn.close()


class AuctionReader:
    """Non-blocking read-only SQLite reader for SimpleAuction (auction.db)."""

    def __init__(self, db_path: Path) -> None:
        self.db_path = db_path

    def get_active_stats(self, now_ms: Optional[int] = None) -> AuctionStats:
        """Return count and total asking price of currently active, unexpired listings."""
        conn = _open_readonly(self.db_path)
        if conn is None:
            return AuctionStats(active_count=0, total_value_cents=0)
        ts = int(time.time() * 1000) if now_ms is None else now_ms
        try:
            row = conn.execute(
                """
                SELECT COUNT(*), COALESCE(SUM(price_cents), 0)
                FROM listings
                WHERE status = 'ACTIVE' AND expires_ms > ?;
                """,
                (ts,),
            ).fetchone()
            if row is None:
                return AuctionStats(active_count=0, total_value_cents=0)
            return AuctionStats(active_count=int(row[0]), total_value_cents=int(row[1]))
        except sqlite3.Error:
            return AuctionStats(active_count=0, total_value_cents=0)
        finally:
            conn.close()

    def get_recent_listings(self, limit: int = 5, now_ms: Optional[int] = None) -> list[AuctionRow]:
        """Return the newest active listings."""
        safe_limit = max(1, min(limit, 20))
        conn = _open_readonly(self.db_path)
        if conn is None:
            return []
        ts = int(time.time() * 1000) if now_ms is None else now_ms
        try:
            rows = conn.execute(
                """
                SELECT id, seller_name, price_cents, created_ms, expires_ms
                FROM listings
                WHERE status = 'ACTIVE' AND expires_ms > ?
                ORDER BY created_ms DESC
                LIMIT ?;
                """,
                (ts, safe_limit),
            ).fetchall()
            return [
                AuctionRow(
                    listing_id=int(r[0]),
                    seller_name=str(r[1]),
                    price_cents=int(r[2]),
                    created_ms=int(r[3]),
                    expires_ms=int(r[4]),
                )
                for r in rows
            ]
        except sqlite3.Error:
            return []
        finally:
            conn.close()
