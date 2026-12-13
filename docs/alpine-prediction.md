# Frizzzle's Dream 地图预测（Ski 0.2.11 / Frizzzle's Dream 0.20.29、0.20.34）

Ski 会自动识别当前维度的 Frizzzle's Dream 生物群系源，并从服务端 `RandomState` 的 `DreamAccess.alpine$terrain()` 读取该世界实际绑定的模型。支持 Frizzzle's Dream 的确定性地形算法 4、冰川地形算法 5、自然山系算法 6 和拟合阿尔卑斯高程算法 7；本次对接 Frizzzle's Dream 0.20.29，包括原尺度和高差扩展预设。算法 6 / 7 都读取共享水位，旧算法支持继续保留。Frizzzle's Dream 为可选模组，不增加硬依赖。

大地图、小地图和路线规划共用这项适配。预测读取模型的 `surface(x, z, true)`，包含种子、地形算法、世界保存的高度上限和细节设置，无需生成或加载远方区块，也不重新构造一份采用默认参数的山体。地图按照当前请求的 1～512 格精度逐格采样，不套用原版预测的 4 格预览插值。

冰川粒雪和完整高山雪块标记为雪，浮冰层及蓝冰标记为冰，裸岩、冰碛、碎石和高山裸土标记为其他地表。新版算法 7 读取 `snowLayers()` 和 `snowfall()`：覆盖为零雪深的草甸不会因为原版群系的高度降温而被误画成雪；岩石、碎石等地表上的薄雪按共享模型标记。`forestFactor()` 与实际群系共同决定林地提示，使用 0.18 的掩码阈值，稀疏散树区仍画为开阔地，不预测单棵树的位置。普通草甸沿用 Ski 的草地颜色，碎石和裸土共用其他地表颜色。

新字段通过可选反射读取。旧版没有这些字段时继续按实际群系与气候估计积雪、林地与冻水；未提供明确雪深的旧模型仍补查 `column(x, z)`，保留陡峭高山地表提升为裸岩的规则。新版模型已有明确雪深和覆盖时不重复查询列。

模型高度向上取整为方块顶面；薄雪不额外抬高预测地面。海平面和维度上下界来自当前世界，不固定为 Y=63 / -64。高差扩展的负海拔干地、海面 Y=-1000、负海拔河湖沿用模型的实际坐标与水位。新版冻水判断读取坡向降雪气候，旧版回退到群系气温；水面高度也检查维度上下界。水面结冰仍是近似判断，实际岸边结冰由区块生成决定。

先发布已加载区块的观测，再将预测按 16×16 个采样点分块，从地图中心向外发送。后台每个切片以 4 毫秒为预算，逐格检查取消，沿用现有分块请求协议和背压；单次地形调用不保证在预算内完成。预测不会覆盖实际区块观测。多人游戏的服务器与客户端都应升级 Ski，服务器还需安装 Frizzzle's Dream；单机由内置服务器执行预测，不需要把种子同步给客户端。

缓存升级到版本 5（见下文 freeride 一节）：读取版本 1～4 的地图缓存时，仅清除旧预测，让服务器重新提供地形。已探索的区块观测和从 LOD 导入的记录保留，无需手动删地图；其他世界的旧预测也会重新请求。网络格式不变。旧版 Frizzzle's Dream 算法 1～3 或接口不兼容时保留未知区域并记录日志，不把 Frizzzle's Dream 错套为原版预测。

这仍是自然地表预测。密度插值、地表规则中的局部变化、洞穴、具体树干、结构、玩家改造和实时积雪以实际区块为准；林地是生物群系级提示。未宣称与最终区块逐方块一致，也未测量速度提升倍数。

兼容测试覆盖新地表类型、薄雪与零雪深、森林掩码、负海拔干地和河湖、越界水位、算法 4～7 的旧接口回退、各级地图精度、已观测地表保护及失败停用；缓存迁移测试覆盖版本 1～3。可选实模测试直接从已发布的 Frizzzle's Dream JAR 加载纯 Java 地形模型，对两种预设各采样 2401 个点，不启动游戏。

2026-10-20 验证：Fabric 全量 269 项测试，264 项通过、5 项跳过、0 项失败；其中新增的 7 项 Frizzzle's Dream 测试全部通过，Mixin 审计通过。Fabric / NeoForge 0.2.11 均构建成功，发行包未包含 Frizzzle's Dream 类。尚未启动游戏做画面对照。

2026-10-22 整理提交时，以 Frizzzle's Dream 0.20.34 的模型重新执行完整测试及双加载器构建：269 项测试中 264 项通过、5 项跳过、0 项失败。两种预设共 4802 个采样点的预测比较通过。该版本在这组 256 格间距的采样点中没有稀有裸土，因此实模测试不再要求采样区必须出现裸土；裸土与其他全部覆盖代码仍由独立分类测试验证。本次未启动游戏或测量性能。

## Freeride 地形（2026-11-15）

Frizzzle's Dream 算法 7 在世界设置 `freeridePreview()` 为真时使用 freeride 模型。Ski 通过可选反射识别这一设置，旧版 Frizzzle's Dream 或其他预设继续走上面的路径，行为不变。

- **按格宽采样**：1 格精度仍用 `surface(x, z, true)`；更宽的格子调用 `surface(x, z, detailed, footprint)`，footprint 为格宽，2 格时保留细节、4 格以上关闭细节，与 Frizzzle's Dream 自己的远景一致。草皮按整格平均：碎石、裸岩等破碎地表占整格一半以上（`mix().share() >= 0.5`）时画成其他地表，不再被格子中心的一小块草代表。
- **窄河不丢**：格宽大于 1 时调用 `riverAcross(格子左上角, 格宽, 格宽/16)`。河宽不足一格、中心没落在水里的河，只要水位高于地面就画成水面（降雪气候下画成冰）。格子本身已有水位时跳过此查询。
- **不再查生物群系**：林地和裸地由模型返回的生态 id 决定。森林、桦木林、针叶林、雪针叶林、雪林、风袭森林和繁花森林在 `forestFactor() > 0.18` 时为林地；石峰、沙滩、雪沙滩和石岸的草皮画为其他地表。旧路径每格还要经过 BiomeSource，相当于整套地形再算一遍，freeride 下省掉这一步。
- **开销上限**：freeride 地形按 8 km 窗口烘焙，首次约 7～8 秒，之后读磁盘缓存。预测只覆盖距请求玩家 16384 格（Frizzzle's Dream 远景默认范围）以内的格子，地图与 Frizzzle's Dream 远景共用已烘焙的窗口；更远的格子保持未知，除非已探索或从 LOD 导入。其他 Frizzzle's Dream 世界和 Tellus 限制在 24576 格内，原版噪声地形不限。

测试用伪造的 freeride 模型检查各级精度的 footprint/细节参数与 `riverAcross` 参数、生态 id 判定的林地与裸地、破碎地表阈值、雪层、窄河与海面，并确认整条路径不调用生物群系源；`GuessReachTest` 检查范围外格子不询问、范围完全覆盖时仍走原有整图预测。尚未用真实 freeride 存档在游戏里对照画面。

构建与完整测试命令（从 Ski 项目目录执行，路径可替换为目标 Frizzzle's Dream JAR）：

```powershell
$env:JAVA_HOME = '<path-to-jdk-21>'
./gradlew.bat :1.21.1-fabric:test :1.21.1-fabric:build :1.21.1-neoforge:build '-PskiAlpinePrediction=<path-to-frizzzles-dream-jar>' --offline --console=plain
```

## 地形适配更新（2026-11-25，Frizzzle's Dream 0.21.0-preview）

- **新增覆盖与薄雪混合**：支持铁路道碴（`13`，其他地表）与林地腐殖层/苔藓（`14`/`15`，草地颜色，叠加薄雪或半数以上新雪混合时画成雪）；广域格 `mix().cover() == 6`（高山雪）占比达到 0.5 时也标记为雪。
- **扩展生态与低地群系**：`wooded()` 补充樱花树林、原始云杉针叶林、黑森林、云林、落叶松高地与低地森林/桦木/繁花/针叶/雪针叶/丛林；`bare()` 补充恶地与低地沙滩/沙漠/石岸；散树草甸和先锋地苔保留草地底色。
- **3D 海蚀崖**：在 freeride 下通过可选反射接入 `seaCliff3DPoint` / `seaCliff3DLodHeight` 预测海蚀崖高度与岩石/草皮/苔藓/碎石台面，低于海平面部分保留海水。
- **缓存版本 6**：`MapCache` 升级到版本 6，读取版本 1～5 的缓存时刷新旧预测（保留已探索观测和 LOD 导入记录），无需手动清除旧地图。

## Freeride 批量预测与二阶段冷窗口流式优化（2026-11-26）

为解决 Freeride 世界中近距全图与远距冷窗口生成过慢问题，在 Frizzzle's Dream 核心包与 Ski 预测桥接层之间协同增加零分配批量地图通道（仍保持零编译依赖，可兼容旧版 Frizzzle's Dream JAR）：

- **Frizzzle's Dream 核心批量接口**：
  - `DreamTerrain.sampleMapTile(...)`：按瓦片直接写入 `outHeight`、`outKind`、`outSurface`、`outPreview`，免去每格分配 `Surface`/`Column` 与跨模块反射装箱；地图预览路径关闭 1 米 `detailed` 与 16-tap 雪面微结构计算，并开启 `pushCachedSecondaryOnly()`（复用已缓存道路、铁路与水系而不触发冷烘焙）。
  - **海洋 early-out（`FreerideWorld.sampleMapColumn`）**：先只读高程页 `map 0`，若确认处于开阔海洋（`< SEA - 16`），直接跳过 `maps 1..8` 解压及水系、气候、林地计算。
  - **64 m 摘要旁路（`FreerideMapSummary`）**：每个 8 km 窗口按 64 m 格网生成 128×128（3 B/cell）LZ4 压缩旁路缓存（`<cache>/map-summaries/`），`scale >= 64` 视图直接查表，避免解压高分辨率页；窗口文件 `freeride-*.bin` 原格式不变。
  - **未烘焙窗口非阻塞诊断与异步准备**：新增 `isMapAreaReady`、`missingMapWindows`、`prepareMapWindowAsync`，支持未落盘/越界区域先返回 `FreerideMacro` 瞬时预览，同时仅在 `FREERIDE_REACH = 16384` 内并发异步烘焙冷窗口。
- **Ski 侧桥接与二阶段流式升级**：
  - `AlpinePrediction` 热方法改用 `MethodHandle` 并优先绑定 `sampleMapTile`（旧版 Frizzzle's Dream 自动回退到 `detailed=false` + 可选 `pushCachedSecondaryOnly`）。
  - `MapPayload` 使用 `land` 高位 band 2（`2 * Surface.LAND`）编码宏观预览，`MapCache` 升级至版本 7（预览质量 `1..10`、精确预测 `17..26`、LOD `33..42`、实际观测 `65..74`），允许预览立即显示并由服务端后台精化。
  - `MapStream.stream(...)` 采用有界工作线程池与自适应分片（16/32/64），Stage 1 先秒级发出全图（已烘焙精确块 + 64 m 摘要 + 冷区宏观预览），Stage 2 以有界并发异步烘焙 `FREERIDE_REACH` 内缺失窗口并仅重推重叠分片。
- **兼容性**：已在 Frizzzle's Dream 0.20.34 上跑通 `MapStreamTest` 与 `AlpinePredictionTest` 的 `DEFAULT`/`EXPANDED` 回归验证（`0.20.34` 测试仅因测试代码自身第 455 行检查 0.21 新增的 `FREERIDE_PREVIEW` 字段而跳过该段）。
