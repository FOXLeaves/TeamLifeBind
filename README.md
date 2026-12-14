<img width="1024" height="500" alt="cm_teamlifebind" src="https://github.com/user-attachments/assets/13d8c04d-9582-46cb-9576-8a81c67ee8f2" />

# TeamLifeBind

**Minecraft 26.4** · [安装与升级](docs/install-0.7.0.md) · [旧版魔法存档导入与恢复](docs/magic-profiles.md) · [界面预览和操作](docs/archive-ui.md)

TeamLifeBind 提供默认的 SUR 合作生存、PVE 十关挑战、RG 肉鸽远征和保留原玩法的 PVP 团队对抗，核心规则是“队友共享生死，一人死亡，全队连坐”。
TeamLifeBind offers default SUR cooperative survival, a ten-stage PVE challenge, RG roguelike expeditions and the original PVP competition, built around shared lives.

PVE 第 5 关的破城巨兽会预告冲撞路线，引它撞上雕纹石柱可获得三秒反击时间。团灭后可在聊天栏查看起因和本次重生结果。RG 管理员可从结算选择「再战本次远征」，也可从大厅输入远征编号。附魔图鉴首页新增双人控场、修路赶路和开荒种田搭配。

The fifth PVE boss telegraphs a charge and is stunned for three seconds on hitting a chiseled stone pillar. Team wipes report the cause and respawn outcome in chat. RG hosts can replay routes by expedition code. The enchantment field guide now includes three playable equipment combinations.

在 Fabric、Forge 和 NeoForge 的 **HTML/CSS 界面**中，按 **F8** 可打开 HUD 编辑器，分别拖动、缩放和保存各组件。九格快捷栏位置固定，学习法术后会常驻显示魔力和三个法术槽的冷却。玩家可空手施法，在选择页预览实时 3D 法球。此前的界面更新也修复了聊天光标、F3＋F4 和配方布局，加入了按模式显示的赛制设置、避让状态栏的通知队列和开局倒计时，并保留透明底、圆角和流体动效。[界面操作说明](docs/archive-ui.md)

此前的[恢复与奖励特效](docs/restoration-vfx.md)、[八类武器／补给／首领效果](docs/combat-vfx.md)、[成长与远征效果](docs/journey-vfx.md)、[20 类魔法攻击结构](docs/magic-delivery-vfx.md)和[14 学派刻纹](docs/vfx-plus.md)继续保留，世界着色器事件共 **24 类**。

SUR、PVE 与 RG 一人即可开始，也可合作游玩；PVP 至少两人，推荐四人及以上。
SUR, PVE and RG support solo or cooperative play. PVP requires at least two players and is recommended for four or more.

这个仓库同时维护 `server (Bukkit/Spigot/Paper)`、`Fabric`、`Forge`、`NeoForge` 四个平台实现，并通过 `common` 模块共享核心规则、语言文本和部分通用逻辑。  
This repository ships synchronized implementations for `server (Bukkit/Spigot/Paper)`, `Fabric`, `Forge`, and `NeoForge`, with a `common` module for the core rules, language assets, and shared logic.

当前游戏内与四端元数据的显示版本固定为 **0.1.2**；文件名与文档中的 **0.7.0** 是本批更新的内部构建编号。
The displayed plugin/mod version is **0.1.2**. **0.7.0** identifies this content build in filenames and documentation.

## 特性速览 / Feature Highlights

- 遇到一群敌人时，可先用潮系铺湿，再接雷系打连锁，或接炎系释放三格蒸幕，让可见敌人失明、减速两秒。枪械也能用回声符芯对同一目标连中三发，将第三发的一部分伤害弹向附近敌人。

- 影系命中发光目标会触发「蚀光」并消耗发光，本击增伤 25%。辉系、灵系、光灵箭、星印剑或模组枪械的彗尾符芯都能起手。完成超位仪式后，施法者可在聊天栏查看整次施法击中的目标数、实际扣血和破盾量。
- 原版 Java 26.4 生存可取得 200 种自定义附魔，覆盖 25 类装备。打开「快捷操作 → 附魔图鉴」查看组合、互斥和指定附魔书的工作台配方。可用悬矢弩接斩空剑，用条播锄播种，用云渡挽具载队友空降。三模组已内置，纯原版和 Paper 可安装独立数据包。[全部附魔、配方与安装方法](docs/survival-enchantments.md)
- Shadow spells consume Glowing for a 25% Eclipse bonus. Completed super-tier rituals report total health and absorption lost. The vanilla Java 26.4 data pack adds 200 survival enchantments across 25 equipment categories. Obtain a lapis block to unlock the level I book recipes. The Chinese field guide is available under Quick Actions. The three mods and the companion resource pack include English enchantment names.

- 三模组的大厅、赛制、开发物品、魔法目录、RG 路线及远征面板使用 **AUI HTML/CSS**，保留分类分页、键盘选择、完整详情与响应式布局。搜索已移除。见[AUI 菜单指南](docs/aui-web-ui.md)及[界面说明](docs/archive-ui.md)。
  Six menu types share embedded **AUI HTML/CSS** across Fabric, Forge and NeoForge, with categories, pagination, keyboard navigation, item details and responsive layouts. Search has been removed. See the [interface guide](docs/archive-ui.md).

- **RG 肉鸽远征**：十层随机遭遇，每层三选一路线、三种挑战词缀与八种团队遗物；默认共享三次重生额度，成长仅本局有效。路线支持团队投票、改票与 20 秒超时。用 `/tlb mode rg` 切换、`/tlb start` 开始；`/tlb rg` 可投票或随时查看本局遗物与进度，见[玩法说明](docs/roguelike.md)。
  **RG Roguelike Expedition** adds seeded encounters, three-route choices, eight party relics and a shared respawn budget. Party voting supports revotes and a 20-second deadline; /tlb rg also opens a live run-build panel. Growth lasts for one run.
- PVE 新增休闲／标准／困难三档，可在赛制菜单或 `/tlb pve easy|normal|hard` 选择；首领显示实时血条，关间预告下一关，通关结算本局难度、击破数和用时。
  PVE now offers Casual, Standard and Hard presets, live boss bars, upcoming-stage previews and run results.
- 默认 **SUR 合作生存**使用持久世界与独立背包、经验、位置记录，支持单人和中途加入；新增 **PVE 十关挑战**，第 5、10 关有首领，关间休整及通关停留均为 20 秒。原 **PVP 团队对抗**及所有子赛制保留，使用 `/tlb mode sur|pve|pvp` 或 `/tlb campaign` 切换。见[三模式玩法与保存规则](docs/play-modes.md)。
  Default **SUR** adds persistent cooperative survival; **PVE** adds ten stages with bosses at stages 5 and 10; **PVP** keeps the original competition. Select a mode through the command or campaign menu. See the [mode guide](docs/play-modes.md).
- 三模组 HUD 使用 HTML/CSS：下方快捷栏、右下生命与饥饿、左下魔力／武器，以及 Boss、对局侧栏和通知。包含三槽冷却、吟唱、换弹与热量，提示跟随改键；魔法选择为三张记忆卡片。见[本批布局与实机预览](docs/archive-ui.md)。
  HTML HUDs show the quickbar, vitals, mana, casting, ammunition, reloads, heat and match status. Spell selection uses three memory cards, with rebound control hints. See the [interface guide](docs/archive-ui.md).
- 新增 **280 种普通魔法 + 20 种超位魔法**：世界自然箱与空投获取法术书，潜行右键学习，每人最多三种。300 条显式规则分别定义首次/重复命中、目标状态、落点、延迟与结束动作，复用 24 种动作及 20 种基础机制；超位具备有序阶段窗口与开收动作。吟唱/飞行/命中/结束使用不同几何与运动配置，包含魔力、冷却、五件伴生物品和随机魔典开局模式。模组使用 **V 施法 / G 轮盘 / Alt + 滚轮**，支持改键；Paper 使用总魔典右键施法、F 切槽。八阶书与伴生物品使用原创透明材质。见[魔法玩法](docs/magic-system.md)、[300 本目录](docs/magic-catalogue.md)和[验证范围](docs/magic-validation.md)。
  **280 ordinary spells and 20 super-tier rituals** add learnable chest/air-drop books, three learned slots, mana, five companion items and a random starter-book mode. Each of the 300 explicit profiles has distinct trigger/condition/target/action combinations built from 24 actions and 20 base mechanics, plus cast/travel/impact/finish geometry. Super-tier stages have ordered time windows and opening/closing actions. Native controls are rebindable **V / G / Alt + scroll**; Paper uses the grimoire with right-click to cast and F to cycle. See the [magic guide](docs/magic-system.md) and [complete catalogue](docs/magic-catalogue.md).
- Fabric / Forge / NeoForge 的空投军械覆盖 Taurus500、Vector45、SCAR-H、SPAS-12、M95、Minigun 和 RPG7。每个成功开启的补给箱仅生成一把随机枪械，没有合成方式，所有武器无限备弹。普通枪保留弹匣和装填时间，Minigun 使用无限供弹与热量限制。Paper 版已移除枪械及其资源，旧枪转换为普通铁马铠。见[枪械玩法](docs/airdrop-weapons.md)。
  Fabric, Forge and NeoForge retain seven independently implemented air-drop guns with infinite reserves and no recipes. Ordinary guns use magazines; Minigun uses continuous feed and heat limits. Paper removes guns and their assets, converting legacy guns into ordinary iron horse armor.
- 模组端魔法改为 **GLSL 着色器视觉，无 Minecraft 魔法粒子**：世界空间法阵、光束、格盾、旋涡和超位星域，使用深度遮挡、独立 HDR 发光与辉光合成；无需安装额外光影或参考模组。Paper 保留粒子表现。见[实现与 GPU 预览](docs/magic-shader-rendering.md)。
  Native magic uses **GLSL world-space effects without Minecraft magic particles**, with depth occlusion, separate HDR radiance and bloom. No extra shader pack or reference mod is required; Paper retains particles. See the [renderer and GPU previews](docs/magic-shader-rendering.md).
- 2026-10-18 修复三端魔法不可见，补入 14 学派主体几何、领域脉冲和多目标附加效果修复；各端生产渲染器已检查 300/300 法术像素输出。显示编号仍为 0.1.2，详情见[本轮修复](docs/magic-fixes-2026-10-18.md)。
- 2026-10-20 修复随身魔法移动拖尾：吟唱、环绕和护盾按玩家渲染位置逐帧跟随，引导仅起点跟随眼位，固定落点效果保持世界坐标。见[跟随修复](docs/magic-follow-fix.md)。
- 2026-10-20 补齐三模组开发测试前的正常魔力保存、重新登录时的残留测试恢复，以及 `/tlb magic teststop` 指令。四端魔力苹果成长仅本局有效，同局重连保留，结束／重开对局或重载记录后上限回到 100；旧探索成长同步清除。单人／本地开房替换自己客户端的模组即可应用本地服务端修复，见[恢复说明](docs/mana-test-reset-fix.md)。
- 四端新增自然生成的**边境要塞、星辉高塔、远行补给仓**，每座分散放置六个物资点，包含基础、军需、奥术与宝藏物资。使用普通自然箱魔法书概率，建筑物资不含枪械；模组仅在比赛主世界的新区块生成，Paper 在大厅之外的主世界类世界生成。水域、陡坡及已有建筑会被避开。见[建筑预览与更新说明](docs/landmarks-and-paper-update.md)。
  All four platforms add naturally generated fortresses, towers and supply depots, each with six loot points. New overworld chunks use natural-chest spell rarity and gun-free supplies; lobby worlds and unsuitable terrain are excluded.

- `/tlb dev` 主目录在 Paper 提供 **12 类**基础测试物品，三个模组提供 **19 类**（额外七把枪）。四端魔法入口均先选 16 分类，再选具体物品和详情；可单件领取，背包满时拒绝魔法发放且不掉落。法术可装入临时测试槽 1–3，给予 300 魔力并清临时冷却；结束、退出、撤权或开局恢复原记录。领取持续检查权限。见[开发者物品目录](docs/dev-item-menu.md)。
  The admin catalog provides 12 base items on Paper and 19 on native mods. All four platforms share the 16-category magic picker, single-item claims and three temporary test slots with restoration of original records.
- 模组默认 **左键开火、右键 ADS、R 换弹**，支持改键。包含平滑 ADS、镜头和持枪后坐力、换弹与拉栓姿态、SPAS-12 可打断逐颗装填、Minigun 16 相位转管及惯性停转；射击与弹药由服务器确认。火箭受墙体阻挡，不破坏方块。
  Native mods use rebindable **left-click fire, right-click aim and R reload**, with ADS, recoil, reload poses, interruptible shell loading and a 16-phase Minigun rotor. The server authorizes shots and ammunition; rockets respect walls and never destroy blocks.
- 模组在没有活动比赛时允许存活、非观察者玩家持有效枪械在大厅测试，无需分队或开局；进入投票或倒计时后暂停使用，正式比赛仅存活参赛者可用。管理员领取权限继续单独检查，正常对局仍只通过空投获得枪械。
  Native mods allow lobby gun testing outside active matches. Voting and countdowns pause gun use; running matches require eligible living participants. Admin claims remain permission-checked, and normal matches obtain guns only from air drops.
- 模组七把原创基础模型共 479 个几何方块，使用原创 `256×256` 战术材质，并配有 13 个独立合成音效。见[原创模型与预览](docs/gun-models.md)、[音效记录](docs/gun-sounds.md)与[验证范围](docs/gun-validation.md)。真人客户端的键位、持枪和声音混音仍待验收。
  Native guns contain 479 base cuboids, a generated `256×256` atlas and 13 synthesized sounds. See [models](docs/gun-models.md), [sounds](docs/gun-sounds.md) and [validation](docs/gun-validation.md). Real-client handling and audio checks remain pending.
- 构建 `0.7.0` 保留床/药水状态、30 秒战斗断线宽限、静默符与侦察火箭，以及可选限命、60 秒屠龙贡献、45 秒据点、阶段任务和终局收圈。游玩模式默认 SUR；子赛制默认经典屠龙、最后一击，据点和收圈默认关闭，竞争胜负仅在 PVP 生效。见[三模式说明](docs/play-modes.md)和[原玩法说明](docs/gameplay-update-0.7.0.md)。
  The default play mode is SUR. Existing limited lives, contribution scoring, control points, tasks and shrinking borders remain available; competitive victory belongs to PVP. See the [mode guide](docs/play-modes.md).
- SUR／PVE 共用一个合作队；PVP 支持 `2-32` 队，并为每队分配独立出生区。
  SUR/PVE use one cooperative team; PVP supports `2-32` teams with dedicated spawn areas.
- 经典赛制中，任意一名队员死亡会触发全队连锁死亡；普通维度可重生，禁复活维度进入旁观。可选限命赛另按团队重生额度决定淘汰。
  In classic matches, one teammate death triggers a team wipe; respawning remains possible outside no-respawn dimensions. Limited-lives matches also apply the team's respawn credits.
- 大厅准备流、内置大厅菜单、计分板、Tab 信息、队伍通报等基础 UI 已同步到四个平台。  
  The lobby-ready flow, built-in lobby menu, scoreboard, tab display, and team announcements are kept aligned across all four platforms.
- 进入比赛场地后会有 `10` 秒观察阶段，此阶段只能转视角、不能移动。  
  After entering the battle area, players get a `10` second observation phase where they can look around but cannot move.
- 默认启用禁复活维度机制，并支持血量同步与队伍床；PVP 保留“首支击杀末影龙获胜”的目标，SUR 不以击龙结束，PVE 以十关通关为目标。
  No-respawn dimensions, health sync and team beds remain. PVP retains dragon victory; SUR continues after dragon kills, while PVE requires clearing ten stages.
- 自定义道具同步四端：追踪轮盘、死亡豁免图腾、生命诅咒药水、共鸣哨、应急绷带、静默符、侦察火箭，并提供开发调试物品箱。插件端通过资源包显示物品外观。
  All platforms share the Tracking Wheel, Death Exemption Totem, Life Curse Potion, Resonance Whistle, Emergency Bandage, Silent Sigil, Scout Rocket and developer test crate. Plugin clients use the resource pack for custom models.
- `0.3.0` 已实现四端大厅规则卡、可选快速节奏和强化图腾平衡档；默认仍为 `CLASSIC` / `CLASSIC`，经典档保留原设计的时间与救援目标，并修复强化图腾吸收容量和致死伤害判定。四端构建、隔离启动及自动检查通过，真人多人对局待验收；配置与数值见 [0.3.0 玩法说明](docs/gameplay-update-0.3.0.md)，测试范围见 [验证记录](docs/gameplay-validation-0.3.0.md)。
  The `0.3.0` update adds a lobby rules card, optional fast pacing and balanced upgraded totems across all platforms. Both defaults remain `CLASSIC`; builds, isolated server boots and automated checks pass. Real-client multiplayer playtesting remains pending.
- `0.4.0` 新增使用原创透明像素材质的共鸣哨与应急绷带、按资格队伍数量分配的动态补给、8 秒开箱争夺和终局目标预告。四端构建、隔离启动与自动检查已通过，真人多人对局待验收；交互、配方和开关见 [0.4.0 玩法说明](docs/gameplay-update-0.4.0.md)。插件玩家须重新下载本次更新的资源包以显示新外观。
  Version `0.4.0` adds a Resonance Whistle and Emergency Bandage with original transparent pixel-art textures, dynamic supply drops, contested opening and advance objective notices. Builds, isolated server boots and automated checks pass; real-client multiplayer playtesting remains pending. Plugin players must download the updated resource pack for the new item appearances. See [the gameplay guide](docs/gameplay-update-0.4.0.md).

## 对局流程 / Match Flow

- **SUR 合作生存**默认在首位玩家登录时自动开始。后来加入的玩家直接加入合作队，世界和生存进度持续保存。  
  Default SUR starts when the first player joins. Later arrivals join the cooperative team in the persistent survival world.
- **切换玩法**时，管理员先用 `/tlb stop` 结束当前会话，再用 `/tlb mode pve|rg|pvp` 选模式。大厅可用 `/tlb ready` 准备，或由管理员用 `/tlb start` 开局。  
  To switch, stop the current session, select PVE, RG or PVP, then ready up in the lobby or have the host start the round.
- **PVE** 要完成十关。**RG** 在每层战斗前由队伍投票选路线和遗物，完成十层通关。**PVP** 按选定的屠龙、贡献或限命规则结算。  
  Clear ten waves in PVE, vote on a route and relic before each of ten RG floors, or compete under the chosen PVP victory rules.

## 平台与目录 / Platforms and Layout

- `common`  
  公共规则层，包含 `TeamLifeBindEngine`、血量预设、语言文本等共享逻辑。  
  Shared rules layer containing `TeamLifeBindEngine`, health presets, language assets, and other common logic.
- `server`
  Paper 插件实现，SUR 使用持久生存世界，PVE／PVP 使用独立比赛场地。
  Paper uses persistent SUR worlds and separate PVE/PVP match worlds.
- `fabric`  
  Fabric 模组实现，使用专用大厅/战斗维度和模组配置文件。  
  Fabric mod implementation using dedicated lobby/battle dimensions and a mod config file.
- `forge`  
  Forge 模组实现，结构与 Fabric/NeoForge 基本同步。  
  Forge mod implementation, kept largely in sync with Fabric and NeoForge.
- `neoforge`  
  NeoForge 模组实现，和 Forge/Fabric 一起维护模组端行为。  
  NeoForge mod implementation maintained alongside the other mod loaders.

## 平台差异 / Platform Differences

- Paper 每局会创建新的比赛世界，并在对局结束后清理旧世界。  
  Paper creates a fresh match world for each round and cleans it up after the game ends.
- Paper 目前还额外提供服务端资源包分发、每玩家语言覆盖、`/tlb zd` 组队模式、以及特殊对局投票流程。  
  Paper currently also provides server-side resource-pack delivery, per-player language overrides, `/tlb zd` team-mode grouping, and special-match voting flow.
- Fabric / Forge / NeoForge 为每局 PVE、RG 和 PVP 创建新的比赛场地，SUR 使用存档的持久生存维度。  
  Fabric, Forge and NeoForge create fresh arenas for each PVE, RG and PVP round. SUR uses the save's persistent survival dimensions.
- 模组端当前使用的关键维度为：  
  The main mod-side dimensions currently used are:
  - `teamlifebind:lobby_overworld`
  - `teamlifebind:battle_overworld`
  - `teamlifebind:battle_nether`
  - `teamlifebind:battle_end`
- server 端的主要配置入口是 [`server/src/main/resources/config.yml`](server/src/main/resources/config.yml)。
The server module is primarily configured through [`server/src/main/resources/config.yml`](server/src/main/resources/config.yml).
- 模组端运行后会把设置写入 `config/teamlifebind/settings.properties`。  
  Mod loaders persist settings into `config/teamlifebind/settings.properties`.

## 命令 / Commands

所有平台通用命令 / Commands available on all platforms:

- `/tlb help`
- `/tlb rules`
- `/tlb menu`
- `/tlb rg` — 远征中投票或查看遗物 / Vote or inspect the current RG expedition
- `/tlb rg replay <编号|random>` — 管理员为下一局选择远征路线 / Set or reset the next RG route code
- `/tlb dev` — 管理员完整测试物品目录 / Admin test item catalog
- `/tlb dev magic` — 按分类选择魔法物品，再单件领取或临时测试 / Choose a magic item, then claim one or test a spell
- `/tlb dev magic <1–7>` — 兼容七页平铺浏览，点击进入详情 / Optional flat pages opening item details
- `/tlb magic list|select <1–3>|cast|focus` — 已学法术、选槽、施法与总魔典补领 / Learned spells, selection, casting and grimoire recovery
- `/tlb magic give <id>` — 管理员领取指定魔法物品 / Admin magic item grant
- `/tlb magic test <id> [1–3]` — 管理员临时替换测试法术槽 / Admin temporary spell test slot
- `/tlb magic teststop` — 结束测试并恢复原知识、魔力与冷却 / Restore original magic state
- `/tlb mode RANDOM_GRIMOIRE` — 下局每人随机一本一阶书 / Random tier-one starter book next round
- `/tlb ready`
- `/tlb unready`
- `/tlb start`
- `/tlb stop`
- `/tlb status`
- `/tlb teams <2-32>`
- `/tlb health <ONE_HEART|HALF_ROW|ONE_ROW>`
- `/tlb healthsync`
- `/tlb healthsync on`
- `/tlb healthsync off`
- `/tlb norespawn`
- `/tlb norespawn on`
- `/tlb norespawn off`
- `/tlb norespawn add <namespace:path>`
- `/tlb norespawn remove <namespace:path>`
- `/tlb norespawn clear`

Paper 额外命令 / Paper-only extra commands:

- `/tlb language`
- `/tlb lang`
- `/tlb zd`
- `/tlb setspawn <teamId>`
- `/tlb clearspawns`
- `/tlb reload`

## 配置 / Configuration

### 新增赛制与地图目标 / Competition Settings

Paper 使用 `gameplay.match-mode`、`gameplay.team-lives`、`gameplay.dragon-victory`、`gameplay.control-point-enabled` 与 `gameplay.border-enabled`；模组配置使用相同键去掉 `gameplay.`。默认 `DRAGON_HUNT` / `3` / `LAST_HIT` / `false` / `false`。限命的 3 是重生额度：前三次普通团灭仍可复活，第四次才淘汰；禁复活维度立即淘汰。设置开局锁定，示例与边界见 [0.7.0 玩法说明](docs/gameplay-update-0.7.0.md)。
Paper stores competition settings under `gameplay`; mod settings use the same unprefixed keys. Defaults preserve dragon hunting and last-hit scoring. Three respawn credits permit three ordinary wipes; the fourth eliminates the team.

### 0.4.0 新物品与补给 / Items and Supplies

共鸣哨与应急绷带默认可合成使用，独立于 `CLASSIC` / `FAST` 节奏和图腾预设。共鸣哨用 2 铜锭 + 1 红石无序合成，右键给本队标记准星位置 12 秒，团队冷却 15 秒且不消耗。应急绷带用 2 纸 + 2 线无序合成，产出 1 个；右键开始 4 秒读条，成功治疗 2 HP、消耗 1 个并进入 30 秒团队冷却。再次右键、受伤、攻击、换掉触发手槽物品、离线、换维度或死亡会打断；无需持续按住右键。
Both new items are craftable by default. The whistle marks a position for the team; a bandage starts a four-second channel on right-click and heals 2 HP on success. Channels do not require holding the button.

补给默认按仍有对局资格的队伍数计算 `clamp(teams, 2, 8)`，提前 60 秒锁定并公布落点；用空主手右键一次补给桶开始 8 秒开箱，离开 3 格、受伤、攻击或换维度会打断，成功后一次性填入战利品。首次要塞提示前 60 秒增加终局目标预告；屠龙胜利归属沿用现有规则。
Supply drops scale from two to eight by eligible team count and announce positions one minute ahead. Right-click once with an empty main hand, then stay within three blocks for the uninterrupted eight-second opening channel. The first stronghold hint receives a one-minute advance notice.

- Paper：`timed-events.supply-drops.dynamic-count: true`；原有 `count: 0` 仍关闭补给，设为 `false` 时采用原固定数量。
- Fabric / Forge / NeoForge：`supply-drops-dynamic-count=true`，关闭后采用原固定数量设置。

完整数值、同步治疗与争夺边界见 [0.4.0 玩法说明](docs/gameplay-update-0.4.0.md)；资源包需要同步更新至 0.4.0。

### 0.3.0 玩法预设 / Gameplay Presets

大厅规则卡与 `/tlb rules` 向所有玩家显示屠龙胜利条件、普通维度约 5 秒复活、禁复活维度观战、队伍共享项目、一队一床限制，以及实际事件开关和末地普通图腾限制。管理员可以在大厅切换比赛节奏与强化图腾平衡；开局会锁定本局配置快照。
The lobby rules card and `/tlb rules` explain victory, respawning, shared team state, the one-bed limit, active events and End totem restrictions. Administrators select presets in the lobby; each match keeps its starting settings.

| 选项 / Option | 默认 / Default | 可选档位 / Alternative |
| --- | --- | --- |
| 比赛节奏 / Match pace | `CLASSIC`：15 / 20 / 30 分钟事件，3 分钟提示间隔 | `FAST`：8 / 10 / 15 分钟事件，2 分钟提示间隔 |
| 强化图腾 / Upgraded totem | `CLASSIC`：保留原设计的时间与救援目标，无额外团队冷却 | `BALANCED`：20 秒再生，总吸收为当前最大 HP 的 50%、上限 8 HP，45 秒团队强化救援冷却 |

事件依次为自动地狱门、补给、首个要塞提示。普通图腾保留原有行为。完整配置示例和两档数值见 [0.3.0 玩法说明](docs/gameplay-update-0.3.0.md)。
The events are automatic Nether portals, supply drops and the first stronghold hint. Ordinary totems retain their existing behavior; see [the gameplay guide](docs/gameplay-update-0.3.0.md) for exact settings.

### Paper

- 队伍数量：`team-count`  
  Team count: `team-count`
- 血量预设：`health-preset`  
  Health preset: `health-preset`
- 随机出生范围：`random-spawn-radius`  
  Random spawn radius: `random-spawn-radius`
- 队伍最小间距：`min-team-distance`  
  Minimum team distance: `min-team-distance`
- 队内出生点扩散半径：`team-spread-radius`  
  Per-team spawn spread radius: `team-spread-radius`
- 开局准备倒计时：`ready-countdown-seconds`  
  Ready countdown seconds: `ready-countdown-seconds`
- 计分板 / Tab / 成就播报开关：  
  Scoreboard / tab / advancement toggles:
  - `scoreboard.enabled`
  - `tab.enabled`
  - `advancements.enabled`
- 服务端资源包配置：  
  Server resource-pack settings:
  - `resource-pack.enabled`
  - `resource-pack.url`
  - `resource-pack.sha1`
- 血量同步开关：`health-sync.enabled`  
  Health-sync toggle: `health-sync.enabled`
- 比赛节奏与强化图腾平衡：`gameplay.match-pace`、`gameplay.totem-balance`，默认均为 `CLASSIC`。
  Gameplay presets: `gameplay.match-pace` and `gameplay.totem-balance`, both defaulting to `CLASSIC`.
- 定时事件配置：  
  Timed-event settings:
  - `timed-events.auto-nether-portals.enabled`
  - `timed-events.anonymous-stronghold-hints.enabled`
  - `timed-events.supply-drops.count`
  - `timed-events.supply-drops.dynamic-count`（默认 `true`）
- 末地图腾限制：`end-totem-restriction.enabled`  
  End-totem restriction: `end-totem-restriction.enabled`
- 禁复活维度列表：`no-respawn.blocked-dimensions`  
  No-respawn dimension list: `no-respawn.blocked-dimensions`

### Fabric / Forge / NeoForge

模组端会把常用设置保存到 `settings.properties`，目前主要包括：  
The mod loaders save their common settings to `settings.properties`, including:

- `team-count`
- `play-mode`（默认 `SUR`；可选 `PVE`、`PVP`）
- `match-mode`（默认 `DRAGON_HUNT`，独立于游玩模式）
- `health-preset`
- `announce-team-assignment`
- `health-sync-enabled`
- `no-respawn-enabled`
- `scoreboard-enabled`
- `tab-enabled`
- `advancements-enabled`
- `end-totem-restriction-enabled`
- `battle-seed`
- `match-pace`（默认 `CLASSIC`）
- `totem-balance`（默认 `CLASSIC`）
- `supply-drops-dynamic-count`（默认 `true`）

## 构建 / Build

四端当前面向 Minecraft **26.4**。构建和运行请用 **Java 26**。显示版本 **0.1.2**，内部构建编号 **0.7.0**。平台模块使用 Java 26 字节码，`common` 保持 Java 21 字节码。Gradle Wrapper 为 9.8.1。具体依赖见 [gradle.properties](gradle.properties)，安装和升级步骤见 [安装指南](docs/install-0.7.0.md)。

All four platforms target Minecraft **26.4** and require **Java 26**. The displayed version remains **0.1.2** and the build number is **0.7.0**. See [installation](docs/install-0.7.0.md) for loader versions.

服务端 API 由官方 Maven 下载，编译不再依赖 `.tools` 内的本机 JAR；请将 `JAVA_HOME` 和 IDE 的 Gradle JVM 指向 JDK 26，客户端启动器也选择 Java 26。Gradle 开发运行任务使用工具链启动器；三种模组元数据都声明最低 Java 26。
The server API is resolved from official Maven; building no longer requires a local API JAR. Set `JAVA_HOME` and the IDE Gradle JVM to JDK 26, and select Java 26 in client launchers. Development tasks use the toolchain launcher, and all three mod loaders receive a Java 26 minimum requirement.

Forge 26.4-67.0.4 的 Java 26 服务端与客户端还需 JVM 参数 `--add-exports=jdk.naming.dns/com.sun.jndi.dns=java.naming`；项目内 Forge 开发启动已包含，玩家启动器及正式服务端按 [安装说明](docs/install-0.7.0.md) 添加。
Forge 26.4-67.0.4 on Java 26 also needs `--add-exports=jdk.naming.dns/com.sun.jndi.dns=java.naming`. Forge development tasks include it; add it to production servers and client launchers as described in [installation](docs/install-0.7.0.md).

构建全部模块 / Build all modules:

```bash
./gradlew build
```

运行 `./gradlew bundleRelease` 可在 `build/distributions/` 生成四端 JAR、原版附魔数据包、服务端资源包及更新说明。
Build the complete release bundle with `./gradlew bundleRelease`; output is in `build/distributions/`.

`0.7.0` 安装步骤见 [安装说明](docs/install-0.7.0.md)，玩法配置见 [玩法说明](docs/gameplay-update-0.7.0.md)。当前 Java 26 构建与运行记录见 [迁移验证](docs/java26-validation.md)；迁移前的 Java 25 玩法测试保留在 [玩法验证](docs/gameplay-validation-0.7.0.md)，0.2.0、0.3.0、0.4.0 验证作为历史保留。
See [0.7.0 installation](docs/install-0.7.0.md), [gameplay settings](docs/gameplay-update-0.7.0.md), and [current Java 26 validation](docs/java26-validation.md). The [pre-migration gameplay validation](docs/gameplay-validation-0.7.0.md) and earlier versions remain historical evidence.

只构建某个平台 / Build a single platform:

```bash
./gradlew :server:build
./gradlew :fabric:build
./gradlew :forge:build
./gradlew :neoforge:build
```

独立平台构建可加 `-Pplatforms=server`（或 `fabric` / `forge` / `neoforge`），跳过其他 loader 的配置与缓存生成；默认仍构建所有平台。
Use `-Pplatforms=server` (or another loader name) to configure only that platform; all platforms remain the default.

```bash
./gradlew :server:build -Pplatforms=server
python scripts/verify-resources.py
```

## 本地运行 / Local Development Runs

根项目已经提供了便捷任务。  
The root project already provides convenience tasks.

启动本地测试服：默认查找 `.tools/spigot-26.4.jar`，也可指定对应版本的 Bukkit/Spigot/Paper JAR。
Start a local test server with a matching Bukkit/Spigot/Paper JAR:

```bash
./gradlew runServer -Pserver_jar=/absolute/path/to/server-26.4.jar
```

启动各平台客户端 / Start platform clients:

```bash
./gradlew runFabricClient
./gradlew runForgeClient
./gradlew runNeoForgeClient
```

启动各平台服务端 / Start platform servers:

```bash
./gradlew runFabricServer
./gradlew runForgeServer
./gradlew runNeoForgeServer
```

补充说明 / Notes:

- `runServer` 会自动准备 `run/server`，并复制最新的通用服务端插件到 `plugins/`；`runPaperServer` 只是兼容别名。
`runServer` prepares `run/server` and copies the latest shared server plugin into `plugins/`; `runPaperServer` remains only as a compatibility alias.
- `run*Client` 现在会正常启动到客户端，而不会再自动连接本地服务器。  
  `run*Client` now starts the client normally and no longer auto-connects to a local server.
- 各平台开发运行目录分别位于 `run/server`、`run/fabric-client`、`run/fabric-server`、`run/forge-client`、`run/forge-server`、`run/neoforge-client`、`run/neoforge-server`。
Development run directories live under `run/server`, `run/fabric-client`, `run/fabric-server`, `run/forge-client`, `run/forge-server`, `run/neoforge-client`, and `run/neoforge-server`.
- 可用 `-Pdev_run_root=.tools/smoke-26.4` 另建测试运行目录。`chunk-preloading` 配置限制同步加载、每 tick 异步提交和未完成请求数。
  Use `-Pdev_run_root=.tools/smoke-26.4` for a separate test environment. `chunk-preloading` bounds synchronous loads, asynchronous submissions and unfinished requests.

## 开发说明 / Development Notes

- 这个项目虽然有 `common` 公共层，但大量完整玩法逻辑仍然分别存在于 `server`、`fabric`、`forge`、`neoforge` 四端。
Even though the project has a `common` layer, a large portion of the gameplay logic still lives separately in `server`, `fabric`, `forge`, and `neoforge`.
- 如果要改规则枚举、文本、血量预设这类基础内容，通常先看 `common`。  
  For core enums, text assets, and health preset changes, `common` is usually the first place to update.
- 如果要改 UI、计分板、Tab、菜单、开局流程、重生、床逻辑、维度流转，通常需要同步四个平台。  
  For UI, scoreboard, tab, menu flow, match start flow, respawn, bed logic, or dimension flow, expect to sync changes across all four platforms.
- `:common:regressionTest` 覆盖经验边界、分队/生命周期和语言回退，并自动加入 `build` 的检查流程。CI 同时构建四端与服务端资源包；多人完整对局仍需试玩。
  `:common:regressionTest` covers experience boundaries, assignments, lifecycle and language fallback, and runs during `build`. CI builds all platforms and the resource pack; full multiplayer matches still require playtesting.
- 规则卡、快速节奏与强化图腾平衡已在 `0.3.0` 实现；共鸣哨、绷带与补给争夺已在 `0.4.0` 完成自动检查。本轮构建 `0.7.0` 已实现其余路线内容，四端自动检查通过；后续按真实多人试玩数据继续调平衡，见[玩法更新路线](docs/gameplay-roadmap.md)。
  Rules and presets shipped in `0.3.0`, and utility items in `0.4.0`. The remaining [roadmap](docs/gameplay-roadmap.md) is implemented in content build `0.7.0`, with automated checks passing. Further balancing will use real multiplayer playtesting.
- 部分代码由AI辅助完成。  
  Some of the code was assisted by AI

## 许可证 / License

本项目使用 [MIT License](LICENSE)。
This project is licensed under the [MIT License](LICENSE).
