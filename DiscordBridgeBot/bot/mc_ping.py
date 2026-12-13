"""Pure-Python asyncio Minecraft Server List Ping (SLP 1.7+ / 1.21+ / 26.3)."""

from __future__ import annotations

import asyncio
import json
import re
import time
from dataclasses import dataclass
from typing import Any, Optional

_LEGACY_COLOR_RE = re.compile(r"§.")


@dataclass(frozen=True, slots=True)
class ServerStatus:
    """Snapshot returned by ping_minecraft_server."""

    online: bool
    host: str
    port: int
    version_name: str = ""
    players_online: int = 0
    players_max: int = 0
    motd: str = ""
    latency_ms: int = 0
    error: Optional[str] = None


def encode_varint(value: int) -> bytes:
    """Encode a non-negative 32-bit integer as a Minecraft protocol VarInt."""
    if value < 0 or value > 0xFFFFFFFF:
        raise ValueError(f"VarInt out of 32-bit range: {value}")
    out = bytearray()
    remaining = value
    while True:
        byte = remaining & 0x7F
        remaining >>= 7
        if remaining != 0:
            byte |= 0x80
        out.append(byte)
        if remaining == 0:
            break
    return bytes(out)


async def read_varint(reader: asyncio.StreamReader) -> int:
    """Decode a Minecraft protocol VarInt from an asyncio StreamReader."""
    num_read = 0
    result = 0
    while True:
        raw = await reader.readexactly(1)
        read = raw[0]
        value = read & 0x7F
        result |= value << (7 * num_read)
        num_read += 1
        if num_read > 5:
            raise ValueError("Malformed VarInt exceeds 5 bytes")
        if (read & 0x80) == 0:
            break
    if result >= 0x80000000:
        result -= 0x100000000
    return result


def _strip_legacy(text: str) -> str:
    return _LEGACY_COLOR_RE.sub("", text)


def flatten_motd(description: Any) -> str:
    """Flatten string, list, or nested Adventure/JSON chat component MOTDs into clean plain text."""
    parts: list[str] = []

    def _walk(node: Any) -> None:
        if node is None:
            return
        if isinstance(node, str):
            parts.append(_strip_legacy(node))
            return
        if isinstance(node, list):
            for item in node:
                _walk(item)
            return
        if isinstance(node, dict):
            text = node.get("text")
            if isinstance(text, str):
                parts.append(_strip_legacy(text))
            extra = node.get("extra")
            if isinstance(extra, list):
                for child in extra:
                    _walk(child)

    _walk(description)
    joined = "".join(parts).replace("\r\n", "\n").strip()
    lines = [re.sub(r"[ \t]+", " ", line).strip() for line in joined.splitlines()]
    return "\n".join(line for line in lines if line)


def _build_packet(packet_id: int, payload: bytes) -> bytes:
    body = encode_varint(packet_id) + payload
    return encode_varint(len(body)) + body


async def ping_minecraft_server(
    host: str,
    port: int = 25565,
    timeout: float = 3.0,
    protocol_version: int = 769,
) -> ServerStatus:
    """Query a Minecraft Java Edition server using Server List Ping without raising on errors."""
    writer: Optional[asyncio.StreamWriter] = None

    async def _query() -> ServerStatus:
        nonlocal writer
        reader, writer = await asyncio.open_connection(host, port)

        host_bytes = host.encode("utf-8")
        handshake_payload = (
            encode_varint(protocol_version)
            + encode_varint(len(host_bytes))
            + host_bytes
            + port.to_bytes(2, "big")
            + encode_varint(1)  # Next state = 1 (Status)
        )
        writer.write(_build_packet(0x00, handshake_payload))
        writer.write(_build_packet(0x00, b""))  # Status Request
        await writer.drain()

        _packet_len = await read_varint(reader)
        packet_id = await read_varint(reader)
        if packet_id != 0x00:
            raise ValueError(f"Unexpected status packet id: {packet_id}")

        json_len = await read_varint(reader)
        if json_len < 0 or json_len > 1_048_576:
            raise ValueError(f"Invalid status JSON length: {json_len}")
        json_raw = await reader.readexactly(json_len)
        data = json.loads(json_raw.decode("utf-8"))

        latency_ms = 0
        try:
            ping_token = int(time.monotonic() * 1000) & 0x7FFFFFFFFFFFFFFF
            t0 = time.perf_counter()
            writer.write(_build_packet(0x01, ping_token.to_bytes(8, "big", signed=False)))
            await writer.drain()
            _pong_len = await read_varint(reader)
            pong_id = await read_varint(reader)
            if pong_id == 0x01:
                _pong_payload = await reader.readexactly(8)
                latency_ms = max(0, round((time.perf_counter() - t0) * 1000))
        except Exception:
            latency_ms = 0

        version_obj = data.get("version") or {}
        players_obj = data.get("players") or {}

        return ServerStatus(
            online=True,
            host=host,
            port=port,
            version_name=str(version_obj.get("name", "Unknown")),
            players_online=int(players_obj.get("online", 0)),
            players_max=int(players_obj.get("max", 0)),
            motd=flatten_motd(data.get("description")),
            latency_ms=latency_ms,
            error=None,
        )

    try:
        return await asyncio.wait_for(_query(), timeout=timeout)
    except asyncio.TimeoutError:
        return ServerStatus(online=False, host=host, port=port, error="Connection timed out")
    except (OSError, asyncio.IncompleteReadError, ValueError, json.JSONDecodeError) as exc:
        return ServerStatus(online=False, host=host, port=port, error=str(exc))
    finally:
        if writer is not None:
            writer.close()
            try:
                await writer.wait_closed()
            except Exception:
                pass
