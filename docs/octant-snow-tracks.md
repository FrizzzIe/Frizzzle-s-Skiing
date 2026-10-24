# Octant 外挂几何雪痕适配（Ski 0.2.5）

旧雪痕仅在每格的四个半格中心采样，不能表达新版 Octant sidecar 的 4×4 表面。旧逻辑还把 `snow=true` 的积雪厚度额外加在选择形状上，而新版载体形状已经包含积雪，造成雪痕悬空。雪地标签也遗漏了 `octant:terrain_snow_block` 和 `octant:snow`。

现在每格检查 16 个 1/4 格列，将雪痕裁切到各自的可见雪面。带积雪的 Octant 使用包含装饰积雪的遮挡形状，兼容旧目录方块和新外挂载体；不重复增加 1/8 格厚度。支持 1.125 高的顶层雪面和有支撑的空列地板雪，无形状的空列不补造雪面。普通雪层仍取可见厚度，而非碰撞厚度。

相邻且等高、属于同一支撑方块的格子合并绘制，纹理坐标沿用原雪痕裁切插值。每片雪痕记录支撑形状，沿用每 32 刻一次的检查：即使方块状态未变，外挂几何变化后也会清除旧雪痕。不同方块不再共用一个失效检查，避免跨格雪痕只检查第一个支撑方块。

两个新增雪地 ID 均为可选标签项；Ski 不依赖 Octant，也不修改其区块存储格式。

## 验证方法

2026-10-15：Fabric 全量测试 237 项，其中 233 项通过、4 项跳过、0 项失败；本次 8 项雪面测试全部通过，包含 Octant `experimental` 真实几何检查。Fabric 和 NeoForge 构建均通过，已检查两个发布 JAR 包含新雪面采样类、新雪地标签及 0.2.5 版本元数据。尚未进行游戏内画面验证。

`TrackSurfaceTest` 覆盖所有 16 列、积雪不重复加厚、1.125 顶层、空列和地板雪、旧版装饰雪、原版 1～8 层雪的可见厚度、细雪、非雪覆盖、同状态几何变化、等价形状重建，以及合并不跨越台阶或空洞。

可选的发布包契约检查直接加载本地 Octant NeoForge 发布 JAR 中的 `QuarterVoxelShapes.withSnow`，生成五组真实形状，共核对 80 个列高及地板支撑结果。该检查使用真实几何函数，世界查询仍由测试夹具提供；不等同于游戏内滑行和光影验证。

```powershell
$env:JAVA_HOME = '<path-to-jdk-21>'
.\gradlew.bat :1.21.1-fabric:test :1.21.1-fabric:build :1.21.1-neoforge:build --offline --console=plain
.\gradlew.bat :1.21.1-fabric:test -I tools/octant-tracks.init.gradle '-PskiOctantContract=<path-to-octant-jar>' --offline --console=plain
```

发布包位于 `fabric/build/libs/ski-fabric-1.21.1-0.2.5.jar` 和 `neoforge/build/libs/ski-neoforge-1.21.1-0.2.5.jar`。关闭游戏，按加载器替换旧 Ski JAR，只保留一个启用的 Ski 版本。
