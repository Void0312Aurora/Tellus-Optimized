# Tellus GPS 0.1.0

适用于当前定制 Tellus Cube-Net 世界的独立客户端附加模组，目标为 Minecraft 1.20.1 与 Tellus 0.8.5 Cube-Net 分支；模组元数据要求 Fabric Loader >=0.16.10，客户端应已安装 Fabric API。

## 使用

- `G`：开关右侧方形 GPS 小地图，移动时自动跟随玩家。
- `N`：打开地图操作界面；再次按 `N` 或 `Esc` 返回游戏，小地图继续显示。
- `+ / =`、`-`：缩放。操作界面内也可点 `+ / −` 或在地图上滚动鼠标滚轮。
- 左键拖动地图：自由浏览；点“回到当前位置”恢复跟随。
- “展开 / 收起”：在右侧小图和大地图之间切换；展开时保留当前浏览中心。
- “复制 WGS84”：复制当前玩家的 `纬度, 经度`，不会复制拖动后的地图中心。
- 所有按键可在 Minecraft 的“选项 → 控制 → 按键绑定 → Tellus GPS”里修改。

地图操作界面不暂停世界。平时使用 `G` 显示 HUD 即可继续正常移动；需要鼠标操作地图时再按 `N`。

## 坐标与底图

显示的是当前 Cube-Net 投影对应的真实世界经纬度，标注为 **WGS84**，与 OpenStreetMap 底图一致。经纬度显示六位小数，复制时保留七位。航向以真北为 0°、顺时针增加；它通过实际曲面投影的局部方向求出，而非直接显示 Minecraft 的 yaw。

GPS 监听 Tellus 已有的客户端布局同步，使用服务器给出的 `faceSize` 和 `apronBlocks` 解析连续玩家坐标。转换复用 Tellus 的标准 Cube-Net 布局、apron 归属和精确球面投影，不加载区块或采样地形。

底图使用 Tellus 已有的在线 OpenStreetMap 瓦片和磁盘缓存。首次查看或切换到尚未缓存的区域、缩放级别时需要网络；已缓存瓦片可复用。底图覆盖到南北纬约 85.05°，高纬度仍显示真实经纬度，并标注底图边界。精确地理极点保留位置，航向显示为“—”。无法解析的网外区域或当前非 Cube-Net 维度会显示定位状态。

高德/腾讯和百度使用各自的坐标体系；复制出的 WGS84 坐标应交给明确支持 WGS84 的工具或地图。此版本使用 OpenStreetMap，未进行 GCJ-02 或 BD-09 偏移。

## 安装与配置

将生产 JAR 放入当前客户端的 `mods` 目录，并重新启动该客户端。服务器沿用现有 Tellus Cube-Net 模组。GPS 作为客户端附加模组加载，未注册方块、物品或世界生成器。

显示偏好保存在当前实例的 `config/tellus-gps.properties`：

```properties
enabled=false
zoom=16
```

默认关闭；缩放范围为 3–19。配置只记录显示开关与缩放级别。关闭地图、切换维度或退出世界时会取消对应瓦片任务并释放纹理。

## 从当前 Tellus 仓库构建

构建入口复用父仓库现有的 Minecraft/Fabric 映射和依赖，只打包 GPS 自身的类和资源：

```sh
./gradlew -I addons/tellus-gps/build.init.gradle \
  :mc1201:gpsTest :mc1201:gpsRemapJar
```

使用父仓库的 [Gradle/JDK 环境](../../docs/README.md#development)，仅当所需工具链和依赖均已缓存时才使用 `--offline`。

生产产物：

```text
addons/tellus-gps/build/libs/TellusGPS-fabric-1.20.1-0.1.0.jar
```

`build/devlibs` 中带 `-dev` 后缀的 JAR 使用开发命名空间，正式游戏请使用 `build/libs` 中的生产产物。
