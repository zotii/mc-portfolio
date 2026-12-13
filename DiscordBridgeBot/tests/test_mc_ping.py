"""Tests for pure-Python Minecraft Server List Ping (SLP) client."""

from __future__ import annotations

import asyncio
import json

import pytest

from bot.mc_ping import encode_varint, flatten_motd, ping_minecraft_server, read_varint


@pytest.mark.asyncio
async def test_varint_roundtrip() -> None:
    for value in (0, 1, 127, 128, 769, 25565, 2_147_483_647):
        encoded = encode_varint(value)
        reader = asyncio.StreamReader()
        reader.feed_data(encoded)
        reader.feed_eof()
        decoded = await read_varint(reader)
        assert decoded == value


@pytest.mark.asyncio
async def test_varint_rejects_out_of_range_and_malformed() -> None:
    with pytest.raises(ValueError):
        encode_varint(-1)

    reader = asyncio.StreamReader()
    reader.feed_data(bytes([0x80, 0x80, 0x80, 0x80, 0x80, 0x01]))
    reader.feed_eof()
    with pytest.raises(ValueError, match="5 bytes"):
        await read_varint(reader)


def test_flatten_motd_handles_plain_legacy_and_components() -> None:
    assert flatten_motd("§aWelcome to §lPaper 26.3§r\n§7Second line") == "Welcome to Paper 26.3\nSecond line"
    component = {
        "text": "",
        "extra": [
            {"text": "BeastsT ", "color": "gold"},
            {"text": "SMP", "extra": [{"text": " [1.21-26.3]"}]},
        ],
    }
    assert flatten_motd(component) == "BeastsT SMP [1.21-26.3]"
    assert flatten_motd(None) == ""


async def _read_slp_packet(reader: asyncio.StreamReader) -> tuple[int, bytes]:
    length = await read_varint(reader)
    data = await reader.readexactly(length)
    sub = asyncio.StreamReader()
    sub.feed_data(data)
    sub.feed_eof()
    packet_id = await read_varint(sub)
    rest = await sub.read()
    return packet_id, rest


@pytest.mark.asyncio
async def test_ping_live_mock_minecraft_server() -> None:
    payload = json.dumps(
        {
            "version": {"name": "Paper 26.3", "protocol": 775},
            "players": {"max": 100, "online": 7},
            "description": {"text": "§6Portfolio ", "extra": [{"text": "Server"}]},
        }
    ).encode("utf-8")

    async def handle_client(reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
        try:
            pid0, _ = await _read_slp_packet(reader)
            pid1, _ = await _read_slp_packet(reader)
            if pid0 == 0x00 and pid1 == 0x00:
                status_body = encode_varint(0x00) + encode_varint(len(payload)) + payload
                writer.write(encode_varint(len(status_body)) + status_body)
                await writer.drain()

                ping_pid, ping_payload = await _read_slp_packet(reader)
                if ping_pid == 0x01:
                    pong_body = encode_varint(0x01) + ping_payload
                    writer.write(encode_varint(len(pong_body)) + pong_body)
                    await writer.drain()
        finally:
            writer.close()
            await writer.wait_closed()

    server = await asyncio.start_server(handle_client, "127.0.0.1", 0)
    port = server.sockets[0].getsockname()[1]
    try:
        status = await ping_minecraft_server("127.0.0.1", port, timeout=2.0)
    finally:
        server.close()
        await server.wait_closed()

    assert status.online is True
    assert status.version_name == "Paper 26.3"
    assert status.players_online == 7
    assert status.players_max == 100
    assert status.motd == "Portfolio Server"
    assert status.latency_ms >= 0
    assert status.error is None


@pytest.mark.asyncio
async def test_ping_offline_and_timeout_never_raise() -> None:
    # Unbound local ephemeral port -> connection refused
    sock_server = await asyncio.start_server(lambda _r, _w: None, "127.0.0.1", 0)
    closed_port = sock_server.sockets[0].getsockname()[1]
    sock_server.close()
    await sock_server.wait_closed()

    offline = await ping_minecraft_server("127.0.0.1", closed_port, timeout=1.0)
    assert offline.online is False
    assert offline.error is not None

    # Slow stalling server -> clean timeout
    async def stall(reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
        try:
            await asyncio.sleep(1.5)
        except asyncio.CancelledError:
            pass
        finally:
            writer.close()

    stalling_server = await asyncio.start_server(stall, "127.0.0.1", 0)
    stall_port = stalling_server.sockets[0].getsockname()[1]
    try:
        timed_out = await ping_minecraft_server("127.0.0.1", stall_port, timeout=0.15)
    finally:
        stalling_server.close()
        await stalling_server.wait_closed()

    assert timed_out.online is False
    assert timed_out.error == "Connection timed out"
