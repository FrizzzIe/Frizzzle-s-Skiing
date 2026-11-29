# Nano XeSS 雪板运动矢量适配

2026-11-29，验证等级：**编译与单测验证，尚未进行游戏内 NFRU 前后观感对比**。

板体和固定器使用自定义网格，不经过原版 `ModelPart.render`；Nano XeSS 原有的骨骼采集不会自动覆盖它们。
第三人称只能继承玩家整体运动，第一人称独立补画还缺少实体上下文。因此雪板自身的俯仰、转角与脚底平移没有完整写入时域运动输入。

`NanoXessMotion` 通过 MethodHandle 可选链接 Nano XeSS 0.2.3 的现有 `EntityVelocityTracker` 接口。
不需要额外依赖或配置，未安装 Nano XeSS 时沿用原始绘制；较旧的 Nano XeSS 缺少接口时记录警告。

`GearModel` 在应用完整板体矩阵后，把板体和固定器包在同一个部件运动作用域中。
单板、左右双板使用各自稳定的键，不能用复用的 `DeckMesh.SKI` 当作左右板的共同标识。
第一人称独立补画单独建立玩家上下文，保留已经构造好的相机相对矩阵，并在 `finally` 中退出。
身体模组通过 GearLayer 绘制时使用正常玩家上下文，原有重复绘制抑制保持不变。

执行的验证命令：

```powershell
.\gradlew.bat :1.21.1-fabric:test --tests dev.ski.client.render.NanoXessMotionTest --tests dev.ski.client.render.GearModelTest --console=plain
.\gradlew.bat :1.21.1-fabric:build :1.21.1-neoforge:build --console=plain
```

新增 5 项测试验证真实生产模型的全部板体 / 固定器顶点、左右历史隔离、工坊贴图、异常恢复、第一人称上下文和缺少 Nano XeSS 的可选链接。
完整 Fabric 测试 279 项，0 失败、0 错误、5 项跳过；Fabric 和 NeoForge 构建成功。
测试端点仅捕获矩阵和调用，不执行 Iris 或 NFRU，不会打入正式 JAR。
另用真实 NeoForge 发布 JAR 与 Nano XeSS 0.2.3 JAR 运行接口链接探针，五个接口全部成功。

仍需在游戏内复测第一 / 第三人称滑行、转向、板面俯仰、遮挡变化及多人。
手持 / 掉落物品的额外动画、雪杖共享 ModelPart 的历史不在本轮板体适配范围内。
本轮只需替换 ski JAR，继续配合已修复的 Nano XeSS 与 Photon 使用。
