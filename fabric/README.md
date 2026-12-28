# Create:NBT No！DB Yes！for Create Fly

该版本适用于 Minecraft **26.1.2**、Java **25**、Fabric Loader **0.19.2 或更新版本**以及 Create Fly **26.1.2-6.0.9-4**。专用服务端可使用 Create Fly 同版本的 `-server.jar`。单人游戏在客户端安装，专用服在服务端安装。兼容的 Create Fly 客户端可直接连接已安装本模组的服务端。[Create Fly 发行页](https://modrinth.com/mod/create-fly/version/wV5IQLKg)

扳手拾取后，物品的 `minecraft:custom_data` 保存四个整数表示的 UUID，构装体载荷以压缩 NBT 持久化到世界存档的 `data/cart_vault/<UUID>.nbt`。备份和迁移世界时应包含这个目录。满包或保存失败会取消拾取。玩家或固定发射器在铁轨上放置 UUID 或兼容的旧内嵌物品时，校验完整数据、生成矿车、挂载和生成装配全部成功才扣件。发射器前方无合适铁轨时维持 Create Fly 的物品弹出逻辑。

Create Fly 原有的拾取权限、禁止拾取配置和物品包大小检查仍然生效。物品包检查针对缩短后的物品。本模组对单份解压 NBT 使用 512 MiB 的读取预算。构装体重新成为实体后仍受 Create Fly 原有的实体同步限制。引用文件保留，允许已有副本继续使用。

## 构建

使用 Java 25，从 `fabric` 目录执行 `./gradlew build`（Windows 使用 `./gradlew.bat build`）。构建使用 Mojang 官方服务端包及相同发行版的 Create Fly。本地构建产物为 `build/libs/create-nbt-no-db-yes-fabric-26.1.2-0.3.0.jar`。已发布的 0.2.6 可从 [GitHub Releases](https://github.com/wuliaoppx/create-nbt-no-db-yes/releases/tag/v0.2.6) 下载。

## 专用服务端验证

仅供开发者使用。按[隔离服准备说明](../HANDOFF.md#开发和验证)，从仓库根目录运行 `python tools/verify.py fabric` 并提供测试服和 Create Fly 专用服 JAR 的路径。脚本在临时世界运行，逐项核对测试结果和退出状态。带 `smoke` 的独立验证包会修改测试世界并停止服务端，请勿放进日常游戏的 `mods`。
