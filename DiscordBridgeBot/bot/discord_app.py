"""discord.py bot wiring slash commands and persistent ticket views."""

from __future__ import annotations

import asyncio
import io
import re
from typing import Optional

import discord
from discord import app_commands
from discord.ext import commands

from bot.bridge_db import BridgeDatabase, format_transcript
from bot.config import BotConfig
from bot.mc_ping import ping_minecraft_server
from bot.mc_storage import AuctionReader, EconomyReader, format_cents

_CHANNEL_SAFE_RE = re.compile(r"[^a-z0-9-]+")


def _slugify_username(name: str) -> str:
    slug = _CHANNEL_SAFE_RE.sub("-", name.lower()).strip("-")
    return slug[:24] or "user"


class TicketControlsView(discord.ui.View):
    """Persistent close button attached inside each created ticket channel."""

    def __init__(self, bot: "DiscordBridgeBot") -> None:
        super().__init__(timeout=None)
        self.bot = bot

    @discord.ui.button(
        label="Close Ticket",
        style=discord.ButtonStyle.danger,
        custom_id="mcbridge:close_ticket",
    )
    async def close_ticket_button(
        self,
        interaction: discord.Interaction,
        _button: discord.ui.Button["TicketControlsView"],
    ) -> None:
        if interaction.guild is None or not isinstance(interaction.channel, discord.TextChannel):
            await interaction.response.send_message("This button only works inside a server ticket channel.", ephemeral=True)
            return

        ticket = self.bot.bridge_db.get_open_ticket_by_channel(interaction.channel.id)
        if ticket is None:
            await interaction.response.send_message("No active open ticket record found for this channel.", ephemeral=True)
            return

        is_owner = interaction.user.id == ticket.owner_discord_id
        member = interaction.user if isinstance(interaction.user, discord.Member) else None
        has_staff_role = bool(
            member and self.bot.config.staff_role_id and any(r.id == self.bot.config.staff_role_id for r in member.roles)
        )
        is_admin = bool(member and member.guild_permissions.manage_channels)

        if not (is_owner or has_staff_role or is_admin):
            await interaction.response.send_message("Only the ticket owner or staff can close this ticket.", ephemeral=True)
            return

        await interaction.response.defer(ephemeral=True)

        entries: list[tuple[str, str, str]] = []
        async for msg in interaction.channel.history(limit=200, oldest_first=True):
            entries.append((msg.created_at.isoformat(), str(msg.author), msg.content))
        transcript_text = format_transcript(ticket.ticket_id, interaction.channel.name, entries)

        self.bot.bridge_db.close_ticket(interaction.channel.id)

        transcript_file = discord.File(
            io.BytesIO(transcript_text.encode("utf-8")),
            filename=f"ticket-{ticket.ticket_id}-transcript.txt",
        )
        try:
            owner_user = interaction.guild.get_member(ticket.owner_discord_id)
            if owner_user is not None:
                await owner_user.send(
                    content=f"Your support ticket **#{ticket.ticket_id}** in **{interaction.guild.name}** has been closed. Transcript attached.",
                    file=discord.File(
                        io.BytesIO(transcript_text.encode("utf-8")),
                        filename=f"ticket-{ticket.ticket_id}-transcript.txt",
                    ),
                )
        except discord.HTTPException:
            pass

        await interaction.followup.send(
            content=f"Ticket #{ticket.ticket_id} closed. Deleting channel in 5 seconds...",
            file=transcript_file,
            ephemeral=True,
        )
        await asyncio.sleep(5)
        try:
            await interaction.channel.delete(reason=f"Ticket #{ticket.ticket_id} closed by {interaction.user}")
        except discord.HTTPException:
            pass


class TicketPanelView(discord.ui.View):
    """Persistent button panel allowing players to open private support tickets."""

    def __init__(self, bot: "DiscordBridgeBot") -> None:
        super().__init__(timeout=None)
        self.bot = bot

    @discord.ui.button(
        label="Open Support Ticket",
        style=discord.ButtonStyle.primary,
        custom_id="mcbridge:open_ticket",
    )
    async def open_ticket_button(
        self,
        interaction: discord.Interaction,
        _button: discord.ui.Button["TicketPanelView"],
    ) -> None:
        if interaction.guild is None:
            await interaction.response.send_message("Tickets can only be opened inside a server.", ephemeral=True)
            return

        if self.bot.bridge_db.count_open_tickets(interaction.guild.id, interaction.user.id) >= 1:
            await interaction.response.send_message(
                "You already have an open ticket. Please close it before opening another.",
                ephemeral=True,
            )
            return

        await interaction.response.defer(ephemeral=True)

        overwrites: dict[discord.Role | discord.Member | discord.Object, discord.PermissionOverwrite] = {
            interaction.guild.default_role: discord.PermissionOverwrite(view_channel=False),
            interaction.user: discord.PermissionOverwrite(view_channel=True, send_messages=True, read_message_history=True),
        }
        if interaction.guild.me is not None:
            overwrites[interaction.guild.me] = discord.PermissionOverwrite(
                view_channel=True, send_messages=True, manage_channels=True, read_message_history=True
            )
        if self.bot.config.staff_role_id is not None:
            staff_role = interaction.guild.get_role(self.bot.config.staff_role_id)
            if staff_role is not None:
                overwrites[staff_role] = discord.PermissionOverwrite(
                    view_channel=True, send_messages=True, read_message_history=True
                )

        category: Optional[discord.CategoryChannel] = None
        if self.bot.config.ticket_category_id is not None:
            found = interaction.guild.get_channel(self.bot.config.ticket_category_id)
            if isinstance(found, discord.CategoryChannel):
                category = found

        channel_name = f"ticket-{_slugify_username(interaction.user.name)}"
        channel = await interaction.guild.create_text_channel(
            name=channel_name,
            category=category,
            overwrites=overwrites,
            reason=f"Support ticket opened by {interaction.user}",
        )

        record = self.bot.bridge_db.open_ticket(
            guild_id=interaction.guild.id,
            channel_id=channel.id,
            owner_discord_id=interaction.user.id,
            topic="Player Support",
        )

        linked_mc = self.bot.bridge_db.get_link(interaction.user.id) or "Not linked"
        embed = discord.Embed(
            title=f"Support Ticket #{record.ticket_id}",
            description=(
                f"Welcome {interaction.user.mention}! Describe your issue below and staff will respond shortly.\n\n"
                f"**Linked MC Account:** `{linked_mc}`"
            ),
            color=discord.Color.green(),
        )
        await channel.send(embed=embed, view=TicketControlsView(self.bot))
        await interaction.followup.send(f"Created ticket {channel.mention}", ephemeral=True)


class DiscordBridgeBot(commands.Bot):
    """Main Discord companion bot wired to Minecraft SLP and Paper SQLite databases."""

    def __init__(self, config: BotConfig) -> None:
        intents = discord.Intents.default()
        super().__init__(command_prefix="!", intents=intents)
        self.config = config
        self.economy_reader = EconomyReader(config.economy_db_path)
        self.auction_reader = AuctionReader(config.auction_db_path)
        self.bridge_db = BridgeDatabase(config.bridge_db_path)
        self._commands_registered = False

    async def setup_hook(self) -> None:
        self.bridge_db.init()
        self.add_view(TicketPanelView(self))
        self.add_view(TicketControlsView(self))

        if not self._commands_registered:
            self._register_slash_commands()
            self._commands_registered = True

        if self.config.guild_id is not None:
            guild_obj = discord.Object(id=self.config.guild_id)
            self.tree.copy_global_to(guild=guild_obj)
            await self.tree.sync(guild=guild_obj)
        else:
            await self.tree.sync()

    def _register_slash_commands(self) -> None:
        @self.tree.command(name="status", description="Show live Minecraft server online status, player count, and MOTD")
        async def status_cmd(interaction: discord.Interaction) -> None:
            await interaction.response.defer()
            status = await ping_minecraft_server(self.config.mc_host, self.config.mc_port)
            if status.online:
                embed = discord.Embed(title="Minecraft Server Online", color=discord.Color.green())
                embed.add_field(name="Address", value=f"`{status.host}:{status.port}`", inline=True)
                embed.add_field(name="Players", value=f"**{status.players_online} / {status.players_max}**", inline=True)
                embed.add_field(name="Version / Ping", value=f"{status.version_name} ({status.latency_ms} ms)", inline=True)
                if status.motd:
                    embed.add_field(name="MOTD", value=status.motd[:1024], inline=False)
            else:
                embed = discord.Embed(title="Minecraft Server Offline", color=discord.Color.red())
                embed.add_field(name="Address", value=f"`{status.host}:{status.port}`", inline=True)
                embed.add_field(name="Details", value=status.error or "Unreachable", inline=False)
            await interaction.followup.send(embed=embed)

        @self.tree.command(name="baltop", description="Show richest players from SimpleEconomy")
        @app_commands.describe(limit="Number of top players to show (1-25)")
        async def baltop_cmd(interaction: discord.Interaction, limit: int = 10) -> None:
            await interaction.response.defer()
            top = await asyncio.to_thread(self.economy_reader.get_baltop, limit)
            summary = await asyncio.to_thread(self.economy_reader.get_economy_summary)
            if not top:
                await interaction.followup.send("No economy records found yet.")
                return
            lines = [
                f"**{idx}. {acc.username}** — `{format_cents(acc.balance_cents, self.config.currency_symbol)}`"
                for idx, acc in enumerate(top, start=1)
            ]
            embed = discord.Embed(
                title="Server Economy Leaderboard",
                description="\n".join(lines),
                color=discord.Color.gold(),
            )
            embed.set_footer(
                text=f"{summary.account_count} accounts • Total supply: {format_cents(summary.total_cents, self.config.currency_symbol)}"
            )
            await interaction.followup.send(embed=embed)

        @self.tree.command(name="balance", description="Check your linked Minecraft balance or another player's balance")
        @app_commands.describe(player="Minecraft username (optional if linked via /link)")
        async def balance_cmd(interaction: discord.Interaction, player: Optional[str] = None) -> None:
            await interaction.response.defer(ephemeral=True)
            target_name = player.strip() if player else self.bridge_db.get_link(interaction.user.id)
            if not target_name:
                await interaction.followup.send(
                    "Provide a Minecraft username or link your account first with `/link <username>`.",
                    ephemeral=True,
                )
                return
            record = await asyncio.to_thread(self.economy_reader.get_balance, target_name)
            if record is None:
                await interaction.followup.send(f"No SimpleEconomy account found for `{target_name}`.", ephemeral=True)
                return
            await interaction.followup.send(
                f"**{record.username}** balance: `{format_cents(record.balance_cents, self.config.currency_symbol)}`",
                ephemeral=True,
            )

        @self.tree.command(name="ahstats", description="Show active listings and market summary from SimpleAuction")
        async def ahstats_cmd(interaction: discord.Interaction) -> None:
            await interaction.response.defer()
            stats = await asyncio.to_thread(self.auction_reader.get_active_stats)
            recent = await asyncio.to_thread(self.auction_reader.get_recent_listings, 5)
            embed = discord.Embed(title="Auction House Market Summary", color=discord.Color.blue())
            embed.add_field(name="Active Listings", value=str(stats.active_count), inline=True)
            embed.add_field(
                name="Total Listed Value",
                value=format_cents(stats.total_value_cents, self.config.currency_symbol),
                inline=True,
            )
            if recent:
                recent_lines = [
                    f"#{row.listing_id} by **{row.seller_name}** — `{format_cents(row.price_cents, self.config.currency_symbol)}`"
                    for row in recent
                ]
                embed.add_field(name="Newest Listings", value="\n".join(recent_lines), inline=False)
            await interaction.followup.send(embed=embed)

        @self.tree.command(name="link", description="Link your Discord account to a Minecraft username or generate a code")
        @app_commands.describe(mc_username="Your Minecraft Java username")
        async def link_cmd(interaction: discord.Interaction, mc_username: str) -> None:
            cleaned = mc_username.strip()
            if not cleaned or len(cleaned) > 16 or " " in cleaned:
                await interaction.response.send_message("Enter a valid Minecraft username (1-16 chars, no spaces).", ephemeral=True)
                return
            code = self.bridge_db.create_link_code(interaction.user.id, cleaned)
            self.bridge_db.set_link(interaction.user.id, cleaned)
            await interaction.response.send_message(
                f"Linked Discord to **`{cleaned}`** (verification code: `{code}`). You can now use `/balance` without arguments.",
                ephemeral=True,
            )

        @self.tree.command(name="unlink", description="Remove your Discord <-> Minecraft account link")
        async def unlink_cmd(interaction: discord.Interaction) -> None:
            removed = self.bridge_db.unlink(interaction.user.id)
            msg = "Your Minecraft account link has been removed." if removed else "Your Discord account is not linked."
            await interaction.response.send_message(msg, ephemeral=True)

        @self.tree.command(name="adminlink", description="Admin: manually link a Discord member to a Minecraft username")
        @app_commands.checks.has_permissions(manage_guild=True)
        async def adminlink_cmd(
            interaction: discord.Interaction,
            member: discord.Member,
            mc_username: str,
        ) -> None:
            cleaned = mc_username.strip()
            if not cleaned or len(cleaned) > 16 or " " in cleaned:
                await interaction.response.send_message("Invalid Minecraft username.", ephemeral=True)
                return
            self.bridge_db.set_link(member.id, cleaned)
            await interaction.response.send_message(f"Linked {member.mention} -> `{cleaned}`.", ephemeral=True)

        @self.tree.command(name="ticketpanel", description="Admin: post a persistent Support Ticket panel in this channel")
        @app_commands.checks.has_permissions(manage_channels=True)
        async def ticketpanel_cmd(
            interaction: discord.Interaction,
            title: str = "Server Support Tickets",
        ) -> None:
            if not isinstance(interaction.channel, discord.TextChannel):
                await interaction.response.send_message("Run this inside a server text channel.", ephemeral=True)
                return
            embed = discord.Embed(
                title=title[:256],
                description="Need help with the server, ranks, or a bug? Click **Open Support Ticket** below to open a private channel with staff.",
                color=discord.Color.blurple(),
            )
            await interaction.channel.send(embed=embed, view=TicketPanelView(self))
            await interaction.response.send_message("Ticket panel posted.", ephemeral=True)
