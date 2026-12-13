"""Entrypoint for DiscordBridgeBot."""

from __future__ import annotations

import logging
import sys

from bot.config import BotConfig
from bot.discord_app import DiscordBridgeBot

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s [%(levelname)s] %(name)s: %(message)s",
)
logger = logging.getLogger("DiscordBridgeBot")


def main() -> int:
    config = BotConfig.from_env()
    if not config.discord_token or config.discord_token == "your_bot_token_here":
        logger.error("DISCORD_TOKEN is missing. Copy .env.example to .env and set your bot token.")
        return 1

    bot = DiscordBridgeBot(config)
    logger.info("Starting DiscordBridgeBot (MC target %s:%d)...", config.mc_host, config.mc_port)
    bot.run(config.discord_token, log_handler=None)
    return 0


if __name__ == "__main__":
    sys.exit(main())
