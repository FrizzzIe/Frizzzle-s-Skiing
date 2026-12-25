# Frizzzle's Skiing

Minecraft 1.21.1 滑雪与单板模组（支持 **Fabric** 与 **NeoForge**），包含下坡雕刻物理、空中抓板与翻转特技、摔倒物理、2D/3D 滑雪地图与智能路线推荐，以及游戏内雪板涂装工坊。

---

## 环境要求

- **Minecraft**: `1.21.1`
- **Java**: `21+`
- **Fabric**: Fabric Loader `>= 0.16.0` + [Fabric API](https://modrinth.com/mod/fabric-api)（推荐安装 [Mod Menu](https://modrinth.com/mod/modmenu) 以打开设置界面）
- **NeoForge**: NeoForge `>= 21.1`（可直接从模组列表打开设置界面）

## 合成与核心玩法

- **滑雪板（Skis）**：木板 + 皮革，穿戴在靴子栏即可滑行，手持木棍可作为雪杖撑地加速。
- **单板（Snowboard）**：木板 + 皮革，支持正反脚切换、前刃/后刃刻滑与多种抓板动作。
- **雪板工坊（Board Workshop）**：放置后右键放入雪板，空手右键进入图层绘画工坊，支持画笔、喷罐、渐变、模板、文字、对称绘制、遮蔽胶带、3D 实时预览与设计样板复用。
- **雪板展示架（Board Rack）**：展示定制好的双板或单板，支持使用喷漆罐与画笔在世界内直接喷绘。
- **混合颜料（Mixed Pigment）**：任意染料合成，用于保存工坊涂装或给手持喷漆罐/画笔补色。

> 雪板工坊与展示架均属于木质方块，可使用斧头快速挖掘（`minecraft:mineable/axe`）。

## 默认键位（可在游戏按键设置中修改）

| 功能 | 默认键位 |
| --- | --- |
| 卸下 / 穿上雪板 | `G` |
| 重心前压 / 空中前空翻 | 鼠标侧键 5（`Mouse 5`） |
| 重心后仰 / 空中后空翻 | 鼠标侧键 4（`Mouse 4`） |
| 重心左倾 / 空中左侧翻 | `Z` |
| 重心右倾 / 空中右侧翻 | `V` |
| 空中抓板（配合方向键切换抓法） | `B` |
| 显示 / 隐藏下山路线引导 | `R` |
| 打开滑雪地图 | `M`（地图内 `V` 切换 2D/3D，`H` 切换海拔/地表，`R` 推荐下坡路线） |

> 如果鼠标没有侧键 4/5，可在「控制 → 按键绑定 → Frizzzle's Skiing」中将前压/后仰改绑为键盘按键。

## 设置与实验性功能

通过 **Mod Menu（Fabric）** 或 **Mods 列表（NeoForge）** 打开 **Frizzzle's Skiing 设置（Frizzzle's Skiing Settings）**：

- **路线与小地图**：调整路线搜索范围、偏好坡度、小地图开关。
- **视角与动作**：调整雪花粒子、身体动态幅度、下坠视线下沉、空翻视角与空中最大转速。
- **遥控器 / 摇杆（Radio or Joystick）**：默认关闭，按需开启后可绑定航模遥控器或手柄通道、校准行程并设置跳跃开关。
- **实验性功能（Experimental）**：默认全部关闭，可在独立页面按需开启：
  - **贴墙滑行（`wall_ride`）**：沿平滑曲面过渡上墙甚至 90° U 型池飞出；多人服启用前建议配合 `allow-flight=true` 测试。
  - **Nano XeSS 雪板运动矢量（`xess_motion`）**：安装 Nano XeSS 时为自定义雪板与固定器网格输出逐部件运动矢量；如遇兼容异常会自动安全降级。

## 可选联动模组

本模组不强制依赖以下任何模组，安装后自动启用增强能力：

- **Frizzzle's Dream**：通过公开只读查询接口实时预测远距离高山地形与路线。
- **Octant**：适配 1/4 格细分雪面与深雪粉雪痕迹。
- **Voxy / Distant Horizons / Tellus**：自动利用 LOD 与远景地形数据扩展地图视野。
- **Nano XeSS**：可选逐部件运动矢量集成（在「实验性功能」中开启）。

## 开发者构建与校验

需要 JDK 21：

```powershell
# 运行核心库与 Fabric 单元测试（含 Mixin 审计）
.\gradlew.bat :core:test :1.21.1-fabric:test --console=plain

# 运行 NeoForge Mixin 审计
.\gradlew.bat :1.21.1-neoforge:runData --console=plain

# 构建、校验并导出双端发行包及 SHA256SUMS.txt（输出至 build/release/）
.\gradlew.bat stageRelease --console=plain
```

## 许可证

本项目基于 [GNU Affero General Public License v3.0](LICENSE)（`AGPL-3.0-only`）开源。
