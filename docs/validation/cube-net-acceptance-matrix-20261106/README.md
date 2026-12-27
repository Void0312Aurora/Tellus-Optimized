# Cube-Net 验收矩阵（2026-11-06）

> 历史矩阵及后续状态说明。原报告和验收材料见 [5abcc47](https://github.com/Void0312Aurora/Tellus-Optimized/blob/5abcc4733debe8ba4a7286aada2ff6fae7161d88/docs/validation/cube-net-acceptance-matrix-20261106/README.md)；本次文档整理并未重新运行完整矩阵。

本矩阵把接缝渲染与跨面运行的验收项拆成两层：**可自动断言的服务端/代码契约** 与 **必须人工执行的客户端观察**。自动层由 `tools/check_cube_net_acceptance.py` 执行，只能证明代码路径与版本门禁仍在位，不能证明渲染、移动或多人行为。

本页保留 2026-11-06 原矩阵的实测结论，同时更新当前可执行的组合和后续已有证据：望江三项已解决，不代表完整渲染矩阵通过。当前唯一构建目标为 Fabric 1.20.1；见[现行状态](../../cube-net-integration-status.md)、[望江结案](../cube-net-wangjiang-acceptance-20261111/README.md)与[客户端复现步骤](../../cube-net-client-acceptance.md)。

## 被测组合

| 维度 | 取值 |
| --- | --- |
| 游戏目标 | Fabric 1.20.1（`mc1201`），Java 17 |
| 原版渲染器 | Indigo（无渲染 mod） |
| Sodium | `0.5.13+mc1.20.1`（精确版本，见 `TellusRenderCompatibility.SUPPORTED_SODIUM_VERSION`） |
| Sodium 其他版本 | 预期 fail closed，不进入 staging |
| Iris / Indium | Iris 1.7.6 + Indium 1.0.36，分「关闭 shader」「开启 shader」两档 |
| Distant Horizons | 历史测试使用 `3.3.1-tellus.1` fork；当前使用适配 1.20.1 的兼容构建。Cube-Net 注册 native chunk LOD；`-Dtellus.dhCubeNetSeamLod=true` 只表示 direct 请求，仍受特征能力门限制，当前不能启用 terrain-only direct 模式。 |
| 维度 | 默认 datapack 维度 `tellus:earth_cube_net`（generator codec ID 为 `tellus:cube_net`） |

## 自动层（无需客户端）

运行：

```powershell
python tools/check_cube_net_acceptance.py                 # 静态检查，秒级
python tools/check_cube_net_acceptance.py --with-gradle   # 追加契约测试
```

2026-11-06 实测：`12/12 static checks passed`。2026-12-27 文档复核再次运行纯静态层，12/12 通过；未运行 `--with-gradle` 或客户端矩阵。

| 编号 | 断言 | 历史结果（2026-11-06） |
| --- | --- | --- |
| A1 | 5 个 Cube-Net 契约测试文件在位（生成器 / transition payload / seam approach / boundary contract / cross-face consistency） | PASS |
| A2 | Sodium staging 仍钉在 `0.5.13+mc1.20.1` | PASS |
| A3 | `-Dtellus.dhCubeNetSeamLod` 请求属性仍存在（静态字符串检查）；实际路由还须满足特征能力门。 | PASS |
| A4–A5 | 客户端状态机保留 PREPARE 入口与 READY/commit 握手 | PASS |
| A6–A9 | 服务端注册 READY / ChunksReceived / Motion / Unsupported 四个 receiver | PASS |
| A10–A11 | 客户端注册 layout 与 boundary hint payload | PASS |
| A12 | 不支持的 Sodium 版本走 fail closed 分支 | PASS |
| G1 | `./gradlew :mc1201:test --tests "com.yucareux.tellus.worldgen.CubeNet*" --offline`（Windows 使用 `.\gradlew.bat`；亦可用上面的 `--with-gradle`） | PASS（2026-11-06 记录 `13/13`，任务 UP-TO-DATE；并非当前实际重跑） |

## 人工层（必须真实客户端）

| 编号 | 组合 | 判定标准 | 既有实测与当前验收边界 |
| --- | --- | --- | --- |
| M1 | Indigo，步行/冲刺双向跨面 | 无重复传送、无回退、位置单调前进 | 历史记录通过，本次未重跑 |
| M2 | Indigo，乘船双向跨面 | 玩家保持骑乘、船不消失、落地不穿模 | 历史记录通过，本次未重跑 |
| M3 | 保存编辑恢复 + 告示牌/箱子同步 | 编辑 overlay 不丢、容器界面可用 | 历史记录通过，本次未重跑 |
| M4 | GeoTP 传送到另一面 | 落地位置正确、进度条出现并在到达后消失 | **未验收** |
| M5 | Sodium 0.5.13 原生 staging 正/反向 | 无黑帧跳变、相机不翻转 | 历史记录通过，本次未重跑 |
| M6 | Sodium 非 0.5.13 版本 | 按 A12 分支 fail closed，不出现半渲染 | [历史实机记录](../../sodium-native-seam-rendering.md)：`0.5.12-beta.2+mc1.20.1` 正常渲染、拒绝 preparation/transfer 并留在源 chart；本次未重跑，其他版本未覆盖。 |
| M7 | Iris 1.7.6，关闭 shader | 与 M5 同标准 | 历史记录通过，本次未重跑 |
| M8 | Iris 1.7.6，开启 shader | 与 M5 同标准 | [2026-10-27 历史受控运行](../sodium-native-20261027/shader-compatibility.md)已观察 shader-on 正反向 promotion / 资源重载；r5.5.1 有 Iris uniform 解析 RuntimeException（Iris 随后继续渲染）。完整视觉验收仍未闭合，本次未重跑。 |
| M9 | DH chunk 模式 | 远处地形与近处接缝同向、无缺口 | [望江同存档 A/B](../cube-net-wangjiang-acceptance-20261111/README.md)已确认 native chunk 路径保留远景特征、隔离灰块/缺失问题；完整跨面视觉矩阵与长期远距稳定性仍未验收。 |
| M10 | DH direct 路径能力门（`-Dtellus.dhCubeNetSeamLod=true` 请求） | 当前 Cube-Net 生成器必须 fail closed 到 native chunk 路径：日志 `path=chunk`，注册时 `seamAware=false featureMode=native-chunk-features`；direct 特征齐全后才可另行做 direct 视觉验收。 | 当前 direct 被禁用；既有 direct 实验不代表其特征完整。不能标记为 direct 视觉 PASS。 |
| M11 | 逐帧零跳变（zero-hold） | 切面帧间无位置空档或可见缺失；Indigo/Sodium、正反向、步行/冲刺分别用逐帧证据判定 | **仍开放**（已有诊断与 READY packet 门控，不等同视觉 PASS；待真实客户端复验） |

## 人工执行步骤

1. 仅在一次性独立测试世界中，按照[客户端复现步骤](../../cube-net-client-acceptance.md#isolated-runs)生成默认 `tellus:earth_cube_net` 维度，使用与 view/simulation distance 匹配的 apron 宽度；创建后重启加载。测试 fixture 的固定坐标需要 scale=1000 与对应维度名，不能直接用于生产存档。
2. 客户端按被测组合安装 mod；DH 使用 chunk 路径。其他 Sodium 版本单独验证 fail closed。
3. 用测试函数定位到已确认可行走的平台起点，按 W 步行/冲刺或乘船，正常移动跨边；不得以跨边 `/tp` 冒充 movement。暖缓存和冷加载分别测试。
4. 记录证据到独立运行目录 `runs/<yyyyMMdd-HHmm>-<组合>/`：客户端/服务端日志、Git revision 与工作树状态、设置、屏幕录制或逐帧截图、`SHA256SUMS`。
5. 按上表逐项判定。重复传送、相机翻转、实体消失或地形空场均须如实记录；M11 不允许用零 near-black 计数、单次 renderer promotion 或静态/PASS 构建代替逐帧连续性。

## 已知限制

- 自动层是源码断言：Sodium 门禁是精确字符串匹配，升级 Sodium 必须同步修改 `TellusRenderCompatibility`，否则 A2 会先失败。
- 当前 DH 能力门还要求 `directLodFeatureSafe()`；Cube-Net 对该能力返回 false，因此请求 direct 仍走 chunk 模式（DH 设为 PRE_EXISTING_ONLY 时不注册该生成器 override）。见 [DH 路由实现](../../../mc1201/src/main/java/com/yucareux/tellus/integration/distant_horizons/DistantHorizonsIntegration.java)及[望江结案](../cube-net-wangjiang-acceptance-20261111/README.md)。
- M11 的 zero-hold 是独立且仍开放的视觉门槛；既有诊断和 READY packet 门控见 [`cube-net-zero-hold-20261106`](../cube-net-zero-hold-20261106/README.md)。GeoTP、完整 shader/renderer 组合、冷加载及多人等未闭合范围也不得被自动层或有限历史观测替代。
