# 雪板画布旋转验证

2026-10-10，当前工作区版本 0.2.3。Minecraft 1.21.1，Java 21；Fabric Loader 0.16.14 / Fabric API 0.116.7，NeoForge 21.1.255。

画布上方新增左右旋转 90° 和复位按钮，支持 R / Shift+R / Home。旋转后自动居中适配窗口，绘画、选择、图案移动、光标和胶带覆盖均使用同一坐标转换；滚轮缩放保留鼠标下的板面位置。旋转视图不修改设计数据或撤销记录。

## 自动测试与构建

新增 `BoardCanvasViewTest` 六项测试覆盖两个旋转方向、四种朝向的全部像素映射、板外坐标、小窗口适配、缩放锚点和图案移动。完整测试为 229 项：225 通过，4 项原有跳过，0 失败，0 错误。Fabric 和 NeoForge 安装包均成功构建。

```powershell
.\gradlew.bat :1.21.1-fabric:test :1.21.1-fabric:build :1.21.1-neoforge:build --console=plain
```

安装包内容和 SHA-256 见 [artifacts.json](workshop-evidence/rotation/artifacts.json)。

## 真实客户端与独立服务器

两个加载器分别运行 `-PskiWorkshopProbe` 流程。客户端实际点击旋转按钮，在横向板面添加中文文字和画笔；验证设计坐标准确、旋转不改变作品、拖动图案及撤销、缩放锚点和平移。六项客户端检查均通过，服务器完成保存、样板、NBT 和世界喷绘检查。

原始报告：[Fabric 旋转](workshop-evidence/rotation/fabric/rotation.json)、[Fabric 服务器](workshop-evidence/rotation/fabric/server.json)、[NeoForge 旋转](workshop-evidence/rotation/neoforge/rotation.json)、[NeoForge 服务器](workshop-evidence/rotation/neoforge/server.json)。

1280 × 720，GUI 缩放 2 和 3 的真实截图均检查通过：

![横向绘画](workshop-evidence/rotation/neoforge/workshop-horizontal.png)

[Fabric 横向画布](workshop-evidence/rotation/fabric/workshop-horizontal.png)、[Fabric 较小界面](workshop-evidence/rotation/fabric/workshop-small-ui.png)、[NeoForge 较小界面](workshop-evidence/rotation/neoforge/workshop-small-ui.png)。
