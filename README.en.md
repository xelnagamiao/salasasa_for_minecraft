# salasasa_for_minecraft Documentation

[简体中文](README.md) | [English](README.en.md)

## Overview

Welcome to **salasasa_for_minecraft**!

Salasasa for Minecraft is a Minecraft mahjong table mod supporting multiple mahjong rulesets, playable both locally and online via remote servers. It comes configured with Chinese Official (Guobiao / MCR), Japanese Riichi, Sichuan Mahjong, and dozens of customizable rule options, with built-in connectivity to the Salasasa showcase server. Players can also host their own SFM-compatible game server or fork the project to play any custom mahjong ruleset with friends inside Minecraft.

Downloads:

- Salasasa Official Download Page: [https://salasasa.cn/minecraft-download](https://salasasa.cn/minecraft-download) (Minecraft 1.21.1 Fabric mod, universal for client & server)
- GitHub Releases: Download the latest `.jar` mod file or `.mrpack` modpack from the repository Releases page

## Features

1. Play multiple mahjong rulesets locally inside your Minecraft world—including Guobiao (MCR), Japanese Riichi, 3-player Riichi (Sanma), Sichuan Bloody Battle, Blood River, Swap-3, Qingque, Hongque, and more—with dozens of additional rulesets from `open_mahjong_unity` planned for ongoing support.

![Local 3D Mahjong Table Gameplay](docs/features/01-local-3d-gameplay.jpg)

2. Connect to a remote server to play cross-server with friends in different Minecraft worlds and cross-platform with players on Web 2D, Android, Steam, and even future VRChat clients. We provide a hosted showcase server, and you can also self-host your own cross-server backend (see the Project Info section below).

![Cross-Platform Online Room Lobby](docs/features/02-online-rooms.jpg)

3. Supports both Competitive and Casual modes. In Competitive mode, you can optionally reveal your hand to bystanders on the server; in Casual mode, all hands are openly visible and the table can be freely broken. Multiple AI bot difficulty levels are included (Tsumogiri Bot, Efficiency Bot, and High-Performance Bot), and in local matches you can add or remove bots at any time—either to take over a seat mid-game or to spectate four bots playing automatically.

![Multi-Difficulty Bots & Local Room Setup](docs/features/03a-waiting-room-bots.jpg)
![Casual Mode Open Hands & Outside Spectating](docs/features/03b-casual-open-hands.jpg)

4. Features ranked matchmaking, cloud replay playback, quick actions, and a comprehensive settings panel with rich per-rule customization—delivering a full standalone mahjong platform experience right inside Minecraft.

![Ranked Matchmaking Queues](docs/features/04a-ranked-match.jpg)
![Replay Playback & Replay Settings](docs/features/04b-game-settings.jpg)
![Riichi Mahjong Room Creation & Rule Options](docs/features/04c-riichi-room-config.jpg)

5. Includes the **Satori Mahjong Table**, where you can practice Riichi Mahjong solo or with friends against the strong Satori AI model. The 3D mahjong table itself was contributed by the author of Satori AI.

![Satori Mahjong Table Lobby](docs/features/05-satori-table.jpg)

6. Dyeable tables and visual customization: use Minecraft dyes in-world to customize table felt colors, and configure hand rack angle/style, call UI style (Majsoul / Tenhou), and reaction glow effects in settings.

![Dyed 3D Mahjong Tables Showcase](docs/features/06-table-dye-appearance.jpg)

## Installation

- **Requirements**: Minecraft `1.21.1`, Fabric Loader `0.19.5` or higher, Java `21`.
- **Fabric API**: Fabric API `0.116.18+1.21.1` is bundled inside the release `.jar`, so no separate installation is required.
- **Setup**: Drop `salasasa_for_minecraft_<version>.jar` into the `mods/` folder on both client and server (client only for singleplayer). Craft a Mahjong Table using wooden stairs and planks, place it down, and right-click an empty chair to sit and play.

## Project Info

### 1. open_mahjong_unity & Self-Hosted Cross-Server Deployment

This project is part of the [open_mahjong_unity](https://github.com/xelnagamiao/open_mahjong_unity) ecosystem and shares rule designs and online protocols with the Salasasa platform:

- Web Platform: [https://salasasa.cn](https://salasasa.cn)
- Steam Store: [https://store.steampowered.com/app/4565740/Salasasa/](https://store.steampowered.com/app/4565740/Salasasa/)
- Community QQ Groups: `906497522` (Salasasa Playtest) | `1084537740` (open_mahjong_unity Dev)
- Discord: [https://discord.gg/RqvxDDgdFH](https://discord.gg/RqvxDDgdFH)
- **Self-Hosted Cross-Server Backend**: To host your own cross-Minecraft / cross-platform mahjong server, deploy [open_mahjong_server](https://github.com/xelnagamiao/open_mahjong_unity) and enter your server domain in the mod's custom server login screen. For quick Minecraft dedicated server deployment, refer to [tools/distribution/compose.yaml](tools/distribution/compose.yaml).

### 2. Support & Sponsorship

<img src="docs/sponsor.png" alt="Support via Alipay / WeChat" width="360" />

If you would like to support ongoing development, you can scan the QR code above or reach the project lead on WeChat: `q1448826180`.

### 3. Future Roadmap

As `open_mahjong_unity` continues to evolve, we aim to progressively support up to 300 mahjong rulesets from around the world.

We also plan to expand into dozens of additional tabletop and card game mods—including Xiangqi (Chinese Chess), Go, Jungle Chess, Bridge, and more—along with a curated modpack featuring a points shop where players can redeem rewards.

## Credits & Licensing

Mahjong Table Design: [satori-mahjong](https://github.com/liereyy2/satori-mahjong) (see [SOURCE.json](SOURCE.json) for upstream repository and commit details).

This mod's source code is licensed under the **MIT License** (see [LICENSE](LICENSE)). Upstream and third-party assets as well as resources with reserved rights remain governed by their original attributions and license terms rather than the MIT License (see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)). Call voice lines are credited to **VOICEVOX:四国めたん**; please retain the included credits and terms when using or redistributing the audio.

- **Project License**: [LICENSE](LICENSE) (MIT License)
- **Call Voice Audio**: VOICEVOX:四国めたん — see [credits.txt](src/main/resources/assets/satori_mahjong/sounds/calls/credits.txt) and [license-voicevox.txt](src/main/resources/assets/satori_mahjong/sounds/calls/license-voicevox.txt)
- **Tile Contact SFX**: Independently synthesized dry tile audio by Satori Mahjong — see [credits.txt](src/main/resources/assets/satori_mahjong/sounds/tiles/credits.txt)
- **Font Glyph Artwork**: Noto Sans CJK (Google Corporation), SIL Open Font License 1.1 — see [NOTO-FONT-LICENSE.txt](src/main/resources/NOTO-FONT-LICENSE.txt)
- **Avatars & Flower Tiles**: See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)

*Last updated: December 6, 2026 — dev ver 0.0.7.0*
