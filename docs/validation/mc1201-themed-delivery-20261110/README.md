# Fabric 1.20.1 主题交付与复现（2026-11-10）

本页保留既有全球旅行主题的历史验收与当前复现入口。原交付涵盖地形/环境、结构、原生生成/存档/独立进程重启和显式回退；历史 Fabric 1.20.1 扩展回归为 656/656，Fabric 1.21.1 为当时的独立结果，不代表本工作树支持该版本。M11 逐帧零跳变仍须真实客户端单独验收，详见[验收矩阵](../cube-net-acceptance-matrix-20261106/README.md)和[旅行验收记录](../cube-net-travel-parity-20261110/README.md)。这些数值不是当前改造后的新测试结果。

## 当前单版本复现

```powershell
.\gradlew.bat --init-script tools/cube-net-travel-regression.init.gradle `
  :mc1201:test --rerun-tasks --offline --no-parallel --max-workers=1 --console=plain
```

[选择入口](../../../tools/cube-net-travel-regression.init.gradle)使用[活动 1.20.1 测试选择](../../../tools/fixtures/cube-net-travel/selected-tests.json)，避免 Windows 长命令限制。当前列表保留 106 个原有选择；只排除了两项被移除的纯历史模型存储抽象测试，原 108 项及 1.21.1 列表仍可按原字节从 `5abcc47` 获取。全量 `./gradlew :mc1201:build` 仍是当前构建与常规回归入口。

`--offline` 需要本机已有 Gradle/Minecraft/Fabric 缓存；真实 GIS 生成/重启控制器还需要外部历史世界、缓存与来源材料。Git 仓库不含这些世界和全部远端数据，不能把测试选择或历史结果当成重新运行真实世界的证明。

原主题链所用的阶段源码、测试报告、失败原件、SNBT、日志和哈希校验材料仍可由 [原验收快照](https://github.com/Void0312Aurora/Tellus-Optimized/tree/5abcc4733debe8ba4a7286aada2ff6fae7161d88/docs/validation/mc1201-themed-delivery-20261110) 及同一提交的 `docs/validation/` 恢复。其历史原件不随本次目录整理改写，也不再作为活动开发树中重复的卷副本。
