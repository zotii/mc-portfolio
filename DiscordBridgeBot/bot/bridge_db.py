"""SQLite WAL persistence for Discord<->Minecraft account links and support tickets."""

from __future__ import annotations

import secrets
import sqlite3
import string
import time
from dataclasses import dataclass
from pathlib import Path
from typing import Iterable, Optional

_CODE_ALPHABET = string.ascii_uppercase + string.digits


@dataclass(frozen=True, slots=True)
class TicketRecord:
    """Persistent support ticket row."""

    ticket_id: int
    channel_id: int
    guild_id: int
    owner_discord_id: int
    topic: str
    status: str
    created_at: int
    closed_at: Optional[int]


class BridgeDatabase:
    """Thread-safe SQLite WAL database managing verification links and ticket lifecycle."""

    def __init__(self, db_path: Path) -> None:
        self.db_path = db_path

    def init(self) -> None:
        """Create database directory, enable WAL mode, and ensure tables exist."""
        self.db_path.parent.mkdir(parents=True, exist_ok=True)
        conn = self._connect()
        try:
            with conn:
                conn.execute("PRAGMA journal_mode=WAL;")
                conn.execute("PRAGMA synchronous=NORMAL;")
                conn.execute("PRAGMA busy_timeout=5000;")
                conn.execute(
                    """
                    CREATE TABLE IF NOT EXISTS account_links (
                        discord_id INTEGER PRIMARY KEY,
                        mc_username TEXT NOT NULL,
                        linked_at INTEGER NOT NULL
                    );
                    """
                )
                conn.execute(
                    """
                    CREATE TABLE IF NOT EXISTS link_codes (
                        code TEXT PRIMARY KEY,
                        discord_id INTEGER NOT NULL,
                        mc_username TEXT NOT NULL,
                        expires_at INTEGER NOT NULL
                    );
                    """
                )
                conn.execute(
                    """
                    CREATE TABLE IF NOT EXISTS tickets (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        channel_id INTEGER UNIQUE NOT NULL,
                        guild_id INTEGER NOT NULL,
                        owner_discord_id INTEGER NOT NULL,
                        topic TEXT NOT NULL,
                        status TEXT NOT NULL DEFAULT 'OPEN',
                        created_at INTEGER NOT NULL,
                        closed_at INTEGER
                    );
                    """
                )
                conn.execute(
                    """
                    CREATE INDEX IF NOT EXISTS idx_tickets_owner_status
                    ON tickets(guild_id, owner_discord_id, status);
                    """
                )
        finally:
            conn.close()

    def _connect(self) -> sqlite3.Connection:
        return sqlite3.connect(self.db_path, timeout=5.0)

    def create_link_code(
        self,
        discord_id: int,
        mc_username: str,
        ttl_seconds: int = 600,
        now: Optional[int] = None,
    ) -> str:
        """Generate a 6-character one-time link code replacing prior pending codes for this user."""
        cleaned = mc_username.strip()
        if not cleaned or len(cleaned) > 16:
            raise ValueError("Minecraft username must be 1-16 characters")
        ts = int(time.time()) if now is None else now
        expires_at = ts + max(60, ttl_seconds)
        code = "".join(secrets.choice(_CODE_ALPHABET) for _ in range(6))

        conn = self._connect()
        try:
            with conn:
                conn.execute("DELETE FROM link_codes WHERE discord_id = ? OR expires_at <= ?;", (discord_id, ts))
                conn.execute(
                    """
                    INSERT INTO link_codes (code, discord_id, mc_username, expires_at)
                    VALUES (?, ?, ?, ?);
                    """,
                    (code, discord_id, cleaned, expires_at),
                )
        finally:
            conn.close()
        return code

    def redeem_link_code(
        self,
        code: str,
        mc_username: str,
        now: Optional[int] = None,
    ) -> Optional[int]:
        """Consume a valid non-expired link code matching mc_username and persist the link."""
        ts = int(time.time()) if now is None else now
        normalized_code = code.strip().upper()
        cleaned_user = mc_username.strip()
        if not normalized_code or not cleaned_user:
            return None

        conn = self._connect()
        try:
            with conn:
                row = conn.execute(
                    """
                    SELECT discord_id, mc_username, expires_at
                    FROM link_codes
                    WHERE code = ?;
                    """,
                    (normalized_code,),
                ).fetchone()
                if row is None:
                    return None
                discord_id = int(row[0])
                expected_user = str(row[1])
                expires_at = int(row[2])
                if expires_at <= ts or expected_user.lower() != cleaned_user.lower():
                    return None
                conn.execute("DELETE FROM link_codes WHERE code = ?;", (normalized_code,))
                conn.execute(
                    """
                    INSERT INTO account_links (discord_id, mc_username, linked_at)
                    VALUES (?, ?, ?)
                    ON CONFLICT(discord_id) DO UPDATE SET
                        mc_username = excluded.mc_username,
                        linked_at = excluded.linked_at;
                    """,
                    (discord_id, cleaned_user, ts),
                )
                return discord_id
        finally:
            conn.close()

    def set_link(self, discord_id: int, mc_username: str, now: Optional[int] = None) -> None:
        """Directly store or overwrite a Discord <-> Minecraft username link."""
        cleaned = mc_username.strip()
        if not cleaned or len(cleaned) > 16:
            raise ValueError("Minecraft username must be 1-16 characters")
        ts = int(time.time()) if now is None else now
        conn = self._connect()
        try:
            with conn:
                conn.execute(
                    """
                    INSERT INTO account_links (discord_id, mc_username, linked_at)
                    VALUES (?, ?, ?)
                    ON CONFLICT(discord_id) DO UPDATE SET
                        mc_username = excluded.mc_username,
                        linked_at = excluded.linked_at;
                    """,
                    (discord_id, cleaned, ts),
                )
        finally:
            conn.close()

    def get_link(self, discord_id: int) -> Optional[str]:
        """Return the linked Minecraft username for a Discord user, if any."""
        conn = self._connect()
        try:
            row = conn.execute(
                "SELECT mc_username FROM account_links WHERE discord_id = ?;",
                (discord_id,),
            ).fetchone()
            return str(row[0]) if row is not None else None
        finally:
            conn.close()

    def unlink(self, discord_id: int) -> bool:
        """Remove a Discord user's Minecraft link. Returns True if a link existed."""
        conn = self._connect()
        try:
            with conn:
                cur = conn.execute("DELETE FROM account_links WHERE discord_id = ?;", (discord_id,))
                return cur.rowcount > 0
        finally:
            conn.close()

    def count_open_tickets(self, guild_id: int, owner_discord_id: int) -> int:
        """Count open tickets owned by a Discord user inside a guild."""
        conn = self._connect()
        try:
            row = conn.execute(
                """
                SELECT COUNT(*) FROM tickets
                WHERE guild_id = ? AND owner_discord_id = ? AND status = 'OPEN';
                """,
                (guild_id, owner_discord_id),
            ).fetchone()
            return int(row[0]) if row is not None else 0
        finally:
            conn.close()

    def open_ticket(
        self,
        guild_id: int,
        channel_id: int,
        owner_discord_id: int,
        topic: str = "General Support",
        max_open_per_user: int = 1,
        now: Optional[int] = None,
    ) -> TicketRecord:
        """Create an OPEN ticket record after enforcing max open tickets per user."""
        ts = int(time.time()) if now is None else now
        safe_topic = topic.strip()[:120] or "General Support"

        conn = self._connect()
        try:
            with conn:
                open_count_row = conn.execute(
                    """
                    SELECT COUNT(*) FROM tickets
                    WHERE guild_id = ? AND owner_discord_id = ? AND status = 'OPEN';
                    """,
                    (guild_id, owner_discord_id),
                ).fetchone()
                open_count = int(open_count_row[0]) if open_count_row is not None else 0
                if open_count >= max_open_per_user:
                    raise ValueError("User already has an open ticket")

                cur = conn.execute(
                    """
                    INSERT INTO tickets (channel_id, guild_id, owner_discord_id, topic, status, created_at)
                    VALUES (?, ?, ?, ?, 'OPEN', ?);
                    """,
                    (channel_id, guild_id, owner_discord_id, safe_topic, ts),
                )
                ticket_id = int(cur.lastrowid)
                return TicketRecord(
                    ticket_id=ticket_id,
                    channel_id=channel_id,
                    guild_id=guild_id,
                    owner_discord_id=owner_discord_id,
                    topic=safe_topic,
                    status="OPEN",
                    created_at=ts,
                    closed_at=None,
                )
        finally:
            conn.close()

    def get_open_ticket_by_channel(self, channel_id: int) -> Optional[TicketRecord]:
        """Fetch an active OPEN ticket by Discord channel ID."""
        conn = self._connect()
        try:
            row = conn.execute(
                """
                SELECT id, channel_id, guild_id, owner_discord_id, topic, status, created_at, closed_at
                FROM tickets
                WHERE channel_id = ? AND status = 'OPEN';
                """,
                (channel_id,),
            ).fetchone()
            if row is None:
                return None
            return TicketRecord(
                ticket_id=int(row[0]),
                channel_id=int(row[1]),
                guild_id=int(row[2]),
                owner_discord_id=int(row[3]),
                topic=str(row[4]),
                status=str(row[5]),
                created_at=int(row[6]),
                closed_at=int(row[7]) if row[7] is not None else None,
            )
        finally:
            conn.close()

    def close_ticket(self, channel_id: int, now: Optional[int] = None) -> bool:
        """Mark an OPEN ticket as CLOSED. Returns True if updated."""
        ts = int(time.time()) if now is None else now
        conn = self._connect()
        try:
            with conn:
                cur = conn.execute(
                    """
                    UPDATE tickets
                    SET status = 'CLOSED', closed_at = ?
                    WHERE channel_id = ? AND status = 'OPEN';
                    """,
                    (ts, channel_id),
                )
                return cur.rowcount > 0
        finally:
            conn.close()


def format_transcript(
    ticket_id: int,
    channel_name: str,
    messages: Iterable[tuple[str, str, str]],
) -> str:
    """Format chronological `(timestamp_iso, author, content)` entries into a clean text transcript."""
    lines = [
        f"Ticket #{ticket_id} — #{channel_name}",
        "=" * 48,
    ]
    for timestamp_iso, author, content in messages:
        clean_content = content.replace("\r\n", "\n").strip() or "[attachment/embed]"
        lines.append(f"[{timestamp_iso}] {author}: {clean_content}")
    return "\n".join(lines) + "\n"
