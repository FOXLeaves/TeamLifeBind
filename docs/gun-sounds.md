# 空投枪械音效

七把枪各有两段基于现场录音的射击声。游戏每次从对应事件中抽取一个变体。冲锋枪和旋转机枪采用较短的尾音和较低的播放增益，步枪、霰弹枪和发射器保留不同长度的录音衰减。第二次混音逐枪增强开火瞬间和低中频。Vector45 换用同场录音中的另一声，发射器混入远处录音的低频衰减，自动枪仍使用短尾。换弹、装弹和拉栓采用机械拟音，旋转机枪沿用原有启停电机声。

## 素材来源

- 手枪、霰弹枪、步枪及远处尾音取自 michorvath 的 CC0 录音。各录音用于游戏音效剪辑。 [9mm 手枪](https://freesound.org/people/michorvath/sounds/427592/) · [22 Magnum](https://freesound.org/people/michorvath/sounds/427594/) · [霰弹枪](https://freesound.org/people/michorvath/sounds/427595/) · [近处步枪](https://freesound.org/people/michorvath/sounds/427596/) · [远处步枪](https://freesound.org/people/michorvath/sounds/427597/)
- 精射步枪的主声和部分机枪变体取自 LilMati 的 CC0 步枪录音。 [Centerfire Rifle Gun Shot 01](https://freesound.org/people/LilMati/sounds/411567/)
- 游戏发射器使用 kurt 发布的 CC0 黑火药爆鸣片段。 [Gunshots](https://opengameart.org/content/gunshots)
- 装填与拉栓取自 SpringySpringo 的 CC0 拟音。 [Gun reload sounds](https://opengameart.org/content/gun-reload-sounds)

## 游戏资源

三模组共用 20 个 48 kHz 单声道 Ogg Vorbis 音效，包含 14 个射击变体及 6 个机构音效。射击事件使用 `teamlifebind:gun.fire.<物品 ID>`，原有字幕和 40–80 格的空间衰减距离对应各自枪械。开火音频经逐枪均衡、瞬态整形和峰值控制后编码，解码后的射击峰值均低于满幅。原始录音和制作记录保留在本地 `.tools/combat-refresh/`。

更新包将音效收录在 Fabric、Forge、NeoForge 的模组 JAR 内。资源校验检查两个射击变体的引用、各端文件一致性和 Ogg 文件的完整性。
