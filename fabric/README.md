# Create:NBT No！DB Yes！for Create Fly

该版本适用于 Minecraft **26.1.2**、Java **25**、Fabric Loader **0.19.2 或更新版本**以及 Create Fly **26.1.2-6.0.9-4**。专用服务端可使用 Create Fly 同版本的 `-server.jar`。单人游戏在客户端安装，专用服在服务端安装。兼容的 Create Fly 客户端可直接连接已安装本模组的服务端。[Create Fly 发行页](https://modrinth.com/mod/create-fly/version/wV5IQLKg)

扳手拾取后，物品的 `minecraft:custom_data` 保存四个整数表示的 UUID，构装体载荷以压缩 NBT 持久化到世界存档的 `data/cart_vault/<UUID>.nbt`。备份和迁移世界时应包含这个目录。旧式内联物品仍能放置。保存失败会取消拾取。玩家或发射器在铁轨上放置引用物品时，只有读取和解析成功才会生成矿车、消耗物品。发射器前方无合适铁轨时维持 Create Fly 的物品弹出逻辑。

Create Fly 原有的拾取权限、禁止拾取配置和物品包大小检查仍然生效。物品包检查针对缩短后的物品。本模组对单份解压 NBT 使用 512 MiB 的读取预算。构装体重新成为实体后仍受 Create Fly 原有的实体同步限制。引用文件保留，允许已有副本继续使用。

## 构建

使用 Java 25，从 `fabric` 目录执行 `./gradlew build`（Windows 使用 `./gradlew.bat build`）。构建使用 Mojang 官方服务端包及相同发行版的 Create Fly。安装文件位于 `build/libs/create-nbt-no-db-yes-fabric-26.1.2-0.2.0.jar`。

## 专用服务端验证

运行 `./gradlew build verificationJar`。在全新的测试服务端的 `mods` 目录同时放入安装文件、Create Fly 同版本的 `-server.jar` 和 `build/libs/create-nbt-no-db-yes-fabric-smoke-0.2.0.jar`。启动测试服后，验证模块会在测试世界组装一辆矿车，执行拾取、玩家放置和发射器放置，检查首次放置是否能直接使用内存，以及无效文件和写入失败时的行为，然后停止服务端。成功标记为 `CART_VAULT_SMOKE_PASS`。验证模块会修改测试世界，不应装入生产服务端。
