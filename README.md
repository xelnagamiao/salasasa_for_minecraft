# salasasa_for_minecraft 开发文档

[简体中文](README.md) | [English](README.en.md)

## 项目简介

欢迎使用 salasasa_for_minecraft！

Salasasa for Minecraft 是一款在Minecraft上支持多种麻将规则的麻将桌模组，支持本地或连接远程服务器进行对局。该mod配置了国标、立直、川麻等多种麻将规则和数十种配置，预设了salasasa示例服务器的连接接口，玩家也可以自己搭建符合SFM服务器接口的任意游戏服务器，或拉取fork二次开发，与朋友在Minecraft上游玩自己设计或喜爱的任意规则。

下载地址：

- Salasasa 官网下载页：[https://salasasa.cn/minecraft-download](https://salasasa.cn/minecraft-download)（Minecraft 1.21.1 Fabric 模组，客户端与服务端通用）
- GitHub Releases：可在仓库 Releases 页面下载最新版 `.jar` 模组文件或 `.mrpack` 整合包

Mod交流（玩家、腐竹、围观者都欢迎！）：

- Salasasa for Minecraft 玩家群：1136412504

## 项目功能

1.在本地 Minecraft 世界进行国标麻将、立直麻将、立直三麻、川麻血战到底、血流成河、换三张、青雀、虹雀等一系列麻将规则的对局，未来还会逐步支持在open_mahjong_unity项目上实装的数十种麻将规则。

![本地 3D 对局](docs/features/01-local-3d-gameplay.jpg)

2.在连接至远程服务器后，可以与不同 Minecraft 服务器的朋友、包括MC以外的客户端，例如Web2D、Android、Steam，未来甚至VRchat等不同客户端的玩家同台竞技。目前我们为mod提供了示例服务器服务，如果您想要部署自己的跨Minecraft服务器，在项目的下一章节我们将提供部署的详细说明。

![跨平台联机大厅](docs/features/02-online-rooms.jpg)

3.支持竞技对局、休闲对局等多种模式，在竞技对局下，您可以在 Minecraft 服务器中开放自己的手牌，在休闲模式，所有玩家的手牌均公开可见，并且麻将桌可以被摧毁。

在此之上，mod还提供了多种强度的机器人级别，包括摸切罗伯特、普通罗伯特与高性能罗伯特；在本地对局中支持随时添加或移除机器人，既可以中途落座接管，也可以观看四名机器人自动对弈。

![设置机器人与本地房间页面](docs/features/03a-waiting-room-bots.jpg)
![休闲模式旁观手牌](docs/features/03b-casual-open-hands.jpg)

4.Mod支持段位匹配、牌谱回放、快捷操作和完整的设置面板，为每个规则提供了大量专业的可选配置，即便在Minecraft当中，也可以体验到类似独立麻将平台的完整功能。

![段位匹配队列](docs/features/04a-ranked-match.jpg)
![牌谱回放](docs/features/04b-game-settings.jpg)
![创建房间面板](docs/features/04c-riichi-room-config.jpg)

5.提供了Satori麻将桌，在该麻将桌上，您可以和日麻安十模型satori进行单人或多人的练习对局，本mod的麻将桌就是Satori AI的作者提供的。

![Satori 麻将桌准备界面](docs/features/05-satori-table.jpg)

6.对麻将桌进行染色和外观设计，支持在游戏内使用染料自定义牌桌颜色，并在设置中调节牌尺视角、吃碰杠鸣牌方式（雀魂式 / 天凤式）与响应光效等外观和交互选项。

![不同染色的实体 3D 麻将桌](docs/features/06-table-dye-appearance.jpg)

## 安装与部署教程

- **运行环境**：Minecraft `1.21.1`、Fabric Loader `0.19.5` 及以上、Java `21`。
- **Fabric API**：发行版 `.jar` 已内嵌 Fabric API `0.116.18+1.21.1`，无需额外单独安装。
- **安装步骤**：将 `salasasa_for_minecraft_<version>.jar` 拖入启动器，或者放入客户端及服务端的 `mods/` 目录后启动即可。
- **合成配方**：salasasa麻将桌使用任意木板围绕上下左右四个任意木楼梯即可合成，satori麻将桌使用salasasa麻将桌加上一颗红石即可合成。

## 项目说明

### 1. open_mahjong_unity 与自建跨服服务器

本项目隶属于 `open_mahjong_unity` 生态，Mod中提供的salasasa服务器是 `open_mahjong_unity` 的示例服务，下面是omu项目的具体说明：

`open_mahjong_unity` 是一款基于 Unity / Python-FastAPI 的麻将平台项目，该项目遵循 MIT 许可协议、免费、开源、支持 PC / 安卓 / iOS 三端互通；目标是支持所有麻将规则，并且提供给玩家自定义规则的选项。

- GitHub 仓库：[https://github.com/xelnagamiao/open_mahjong_unity](https://github.com/xelnagamiao/open_mahjong_unity)
- Web 端：[https://salasasa.cn](https://salasasa.cn)
- Steam 商店页：[https://store.steampowered.com/app/4565740/Salasasa/](https://store.steampowered.com/app/4565740/Salasasa/)
- Salasasa 平台测试群：906497522 ｜ 开发交流群：1084537740
- Discord：[https://discord.gg/RqvxDDgdFH](https://discord.gg/RqvxDDgdFH)
- **自建跨服联机服务器**：如需搭建自己的跨 Minecraft / 跨平台麻将服务器，可部署 [open_mahjong_server](https://github.com/xelnagamiao/open_mahjong_unity) 作为后端对局服务器，并在 mod 内的自定义服务器登录界面填写自建服务器地址；如需快速启动 Minecraft 专用服环境，可参考仓库中的 [tools/distribution/compose.yaml](tools/distribution/compose.yaml)。

### 2. 赞助支持

<img src="docs/sponsor.png" alt="赞助支持（支付宝 / 微信）" width="360" />

如想要支持赞助我们的服务器，可扫描上方二维码

### 3. 未来目标

open_mahjong_unity 的目标是持续推进开发进度，并最终支持超过300种全世界的麻将规则。

salasasa_for_minecraft 的目标是未来制作象棋，围棋，斗兽棋，桥牌等数十种棋牌类mod，并且设计一个整合包，实现在minecraft中游玩绝大多数人类广泛流传的桌面游戏，并且提供积分商店供玩家兑换物品

## 来源与许可说明

麻将桌设计：[satori-mahjong](https://github.com/liereyy2/satori-mahjong) （项目基于此麻将桌进行开发，非常感谢！）

本 Mod 源代码采用 MIT 许可证（详见根目录 [LICENSE](LICENSE)）；上游及第三方素材与部分保留权利的资源仍遵循各自的原始署名与授权条款，不直接适用 MIT 许可证（详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)）。鸣牌语音署名 VOICEVOX:四国めたん；使用与转发语音时须保留随附的署名和条款。

- **项目许可证**：根目录附有 [LICENSE](LICENSE)（MIT 许可证）。
- **鸣牌配音**：VOICEVOX:四国めたん，随附 [credits.txt](src/main/resources/assets/satori_mahjong/sounds/calls/credits.txt) 与 [license-voicevox.txt](src/main/resources/assets/satori_mahjong/sounds/calls/license-voicevox.txt)。
- **麻将牌音效**：Satori Mahjong 原项目独立合成的干声接触音，见 [credits.txt](src/main/resources/assets/satori_mahjong/sounds/tiles/credits.txt)。
- **字形与字体素材**：Noto Sans CJK（Google Corporation），遵循 SIL OFL 1.1，见 [NOTO-FONT-LICENSE.txt](src/main/resources/NOTO-FONT-LICENSE.txt)。
- **玩家头像与花牌素材**：详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。


*最后更新：2026年12月7日 dev ver 0.0.9.0*
