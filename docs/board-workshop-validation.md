# 雪板工坊 0.2.0 验证记录

验证日期：2026-10-10。Minecraft 1.21.1，Java 21，Windows 11；Fabric Loader 0.16.14 / Fabric API 0.116.7，NeoForge 21.1.255。

## 构建与回归

```powershell
.\gradlew.bat :1.21.1-fabric:test :1.21.1-fabric:build :1.21.1-neoforge:build --console=plain
```

最终构建成功。217 项测试，213 项通过、0 失败、0 错误、4 项跳过。新增绘画相关 12 项全部通过；原有跳过项属于可选 API、地图缓存和路线验证，见 [tests.json](workshop-evidence/tests.json)。两个安装包中的版本、客户端 mixin、工坊类、配方、模型与 JSON 资源已检查。

安装包校验值与字节数见 [artifacts.json](workshop-evidence/artifacts.json)。Fabric 安装包为 `ski-fabric-1.21.1-0.2.0.jar`，NeoForge 安装包为 `ski-neoforge-1.21.1-0.2.0.jar`。

## 绘画逻辑

| 验证 | 证据 |
| --- | --- |
| 中文名称、文字、图层和四个板面可无损保存与恢复 | `BoardDesignTest.drawingRoundTripRetainsEditableLayersChineseAndAllSurfaces` |
| 截断、未知格式、超大压缩数据、解压炸弹被拒绝 | `BoardDesignTest.truncatedAndBombAndUnknownFormatsAreRejected` |
| 锁定图层、坐标范围、路径量和绘制成本有上限 | `BoardDesignTest.lockedLayersAndExpensiveAdversarialPathsAreBounded` |
| 路径旋转和缩放改变实际形状 | `BoardDesignTest.rotatingAndScalingAPathTransformsTheActualShape` |
| 新笔画与移动图案计费，命名和图层整理不计费 | `BoardDesignTest.portableBlueprintCostsPaintOnlyForNewVisualWork` |
| 实际板形裁切、柔边喷涂与持续积色、胶带与揭除、橡皮露出下层、可见区域填色、渐变与透明度、左右独立、图案与文字 | `BoardRasterTest` 七项测试 |

喷涂测试还验证了重复叠色不会溢出颜色通道，已修正整数透明度合成中的舍入问题。

## 真实游戏流程

Fabric 与 NeoForge 均启动了独立服务器和真实客户端。自动流程实际操作工坊界面、原版使用物品网络和服务器菜单，完成中文贴字、画笔、保存样板、世界喷绘、复刻设计和穿戴雪板。

| 验证 | Fabric | NeoForge |
| --- | --- | --- |
| 工坊方块、菜单和资源加载 | 通过 | 通过 |
| 保存设计、生成样板、服务器署名 | 通过 | 通过 |
| 工作台方块实体 NBT 无损恢复 | 通过 | 通过 |
| 雪板物品 NBT 无损恢复 | 通过 | 通过 |
| 过期保存、乱序上传被拒绝 | 通过 | 通过 |
| 大设计使用多分片，缺颜料时原子拒绝 | 通过 | 通过 |
| 大设计成功保存，实际材料扣除量准确 | 通过 | 通过 |
| 世界按住右键喷绘修改同一份设计 | 通过 | 通过 |
| 样板通过真实 `useOn` 复刻到展示架雪板 | 通过 | 通过 |
| 草稿写入、读取恢复、保存后的清除 | 通过 | 通过 |

原始报告：[Fabric 服务器](workshop-evidence/fabric/server.json)、[Fabric 草稿](workshop-evidence/fabric/client.json)、[NeoForge 服务器](workshop-evidence/neoforge/server.json)、[NeoForge 草稿](workshop-evidence/neoforge/client.json)。

NBT 验证调用游戏的真实序列化与解析接口，比较完整设计字节。草稿验证实际写入游戏目录并读取，不使用内存替身。

## 两个客户端的同步

NeoForge 验证同时连接主客户端 `Dev` 和旁观客户端 `WorkshopObserver`。主客户端编辑、保存、世界喷绘和复刻样板；旁观客户端通过正常区块实体网络收到两块雪板。

服务器确认另一个在线玩家不能同时打开编辑菜单。旁观客户端确认已收到编辑作品、额外喷涂笔画和样板复刻作品；其工作台和展示架两份完整设计的 SHA-256 均与服务器一致。

| 设计 | 服务器与旁观者共同的 SHA-256 |
| --- | --- |
| 世界喷涂后的工作台雪板 | `6422f93767bcf506cc18571aebc033347b002737ea39289e5a26d8117fa8a549` |
| 样板复刻的展示架雪板 | `ef27df35793fde7e8666cfab35c0015d330f912e85581029127b30cb74f3fc0a` |

原始报告：[旁观客户端](workshop-evidence/neoforge/observer.json)、[服务器](workshop-evidence/neoforge/server.json)。

## 画面检查

检查了中文字符、保存状态、板面与板底、实际板形、三维预览、世界工作台、穿戴的第一人称与第三人称雪板，以及背包物品显示。1280 × 720 的 GUI 缩放 2 和 3 均检查；较矮面板可以滚动。

下列图片来自真实游戏截图：

![工坊三维预览](workshop-evidence/neoforge/workshop-preview.png)

![已保存的中文设计与画笔](workshop-evidence/neoforge/workshop-saved.png)

![背包与穿戴的定制雪板](workshop-evidence/neoforge/workshop-inventory.png)

[世界喷绘](workshop-evidence/neoforge/workshop-world.png)、[第一人称](workshop-evidence/neoforge/workshop-worn.png)、[第三人称](workshop-evidence/neoforge/workshop-third-person.png)、[较小界面](workshop-evidence/neoforge/workshop-small-ui.png)、[另一位玩家的画面](workshop-evidence/neoforge/workshop-observer.png)。Fabric 的同类截图保存在 [workshop-evidence/fabric/](workshop-evidence/fabric/)。

本次画面验证使用原版渲染。四种表面效果由纹理实现；未将第三方光影包的真实反射作为验收依据。测试世界只绑定本机地址，正常游戏不会自动创建或修改验证场景。
