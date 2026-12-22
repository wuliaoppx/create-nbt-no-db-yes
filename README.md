# Create:NBT No！DB Yes！· 矿车装配存储

Create:NBT No！DB Yes！是 Create 附属模组。用扳手拾取矿车装配后，物品只用 UUID 引用装配。UUID 本体占 16 字节，Forge 1.20.1 版放在物品的 `tag` 里，较新版本放在 `minecraft:custom_data` 组件里。原有的自定义名称等信息继续保留。完整装配数据另存为世界目录下 `data/cart_vault/` 里的 `.nbt` 文件，主世界、下界和末地共享该世界的记录。

| 加载器 | Minecraft | 前置模组 | Java |
| --- | --- | --- | --- |
| Forge 47.4.32 | 1.20.1 | [Create 6.0.8](https://modrinth.com/mod/create/version/8amzvn9x) | 17 |
| NeoForge 21.1.268 | 1.21.1 | [Create 6.0.10](https://modrinth.com/mod/create/version/UjX6dr61) | 21 |
| Fabric Loader 0.19.2 | 26.1.2 | [Create Fly 26.1.2-6.0.9-4](https://modrinth.com/mod/create-fly/version/wV5IQLKg) | 25 |

把对应的 Create:NBT No！DB Yes！JAR 和前置模组放进 `mods`。单人游戏装在客户端。多人游戏建议服务端和客户端安装同一构建，存档读取与写入由服务端处理。

## 存档行为

- 手持放置和发射器在铁轨上放置时按 UUID 读取装配数据。数据缺失或无法读取时保留物品。旧的内嵌 NBT 物品仍可直接放置，再次拾取时写入存档存储。
- 存储使用 GZIP 压缩的 NBT，每个 UUID 对应一条独立记录。写入采用同目录临时文件和原子移动，记录写完后才生成 UUID 引用。一次读取只加载对应的装配，无需运行 SQL 服务。
- 写盘失败时，Forge 和 NeoForge 版回退到 Create 原有的内嵌格式并遵守物品 NBT 大小上限。Fabric 版保留世界中的矿车装配，待存储恢复后可重试拾取。
- 备份或迁移世界时保留 `data/cart_vault/`。把 UUID 物品单独导出到另一个世界或服务器会丢失其数据来源。卸载前应在已安装模组的世界内放出这些装配。
- 跨 Minecraft 大版本升级前，先在原版本放出需要迁移的 UUID 矿车装配。外置记录保存的是对应版本的 Create 装配 NBT，记录内容不经过原版物品的数据升级流程。
- 放置后保留记录，以支持物品副本和存档回滚。长期反复拾取会积累历史记录，当前版本没有自动清理。
- 主要减少物品随玩家背包、容器和掉落物保存或同步时携带的数据。拾取与放置会发生压缩写入和读取。装配成为世界实体后仍由 Create 或 Create Fly 保存与同步，超大型装配仍可能触及上游的实体同步限制。

## 装配缓存

0.2.0 起，装配仍在拾取时写入存档。写入成功后，小记录的 GZIP 字节会进入内存缓存。命中时直接从内存读取，仍会解压并由 Create 还原装配。读到的完整记录也会进入缓存。

所有活动存档共享默认 **10 MiB** 的缓存预算，各存档的条目按会话隔离。最后访问超过 **10 分钟**的条目过期，预算用尽时优先释放最久未访问的条目，放不下的记录直接走文件流。预算计入缓存及采集缓冲的分配容量和估算管理开销。Java 解压和生成装配的临时内存另计。可以添加 JVM 参数 `-Dcart_vault.cacheMiB=0` 关闭缓存，或把 `0` 换成所需的正整数 MiB。

停服或退出单人世界时清空对应缓存。运行期间命中缓存时不会检查外置文件是否已被替换，手动修复或恢复 `data/cart_vault/` 中的记录应在关服后进行。

## 在 1.21.1 检查物品 NBT

手持用扳手拾取的矿车装配，在有命令权限的游戏内运行 `/data get entity @s SelectedItem`。新物品的 `components` 里会出现 `"minecraft:custom_data": {cart_vault: [I; …]}`，并移除 `create:minecart_contraption_data`。要单独查看 UUID，可运行 `/data get entity @s SelectedItem.components."minecraft:custom_data".cart_vault`。

`/data get entity @s` 输出整个玩家实体的数据，包含背包、配方书及其他字段。检查物品大小时请指定 `SelectedItem`。

## 从源码构建

在对应的 Forge、NeoForge 或 Fabric 工程目录运行 `gradlew.bat build`。构建产物在各自的 `build/libs/`。Linux 或 macOS 使用 `./gradlew build`。安装 Forge 版时使用没有 `-unobfuscated` 后缀的 JAR。

Forge 和 NeoForge 提供 `gradlew.bat runGameTestServer -PverifyCartVault` 测试入口，覆盖扳手拾取、方块与名称还原、旧物品放置、发射器、缺失 UUID 和实体生成被取消。Forge 测试还检查了损坏记录。单独运行共享存储测试可用 JDK 17 或更高版本编译 `CartStore`、`CartCache` 和 `CartStoreTest`，再运行 `io.github.cartvault.storage.CartStoreTest` 并传入可写的临时目录路径。

## 许可证

Create:NBT No！DB Yes！的源码和文档采用 [MIT 许可证](LICENSE)。仓库中的 Gradle Wrapper 脚本和 JAR 依原有的 Apache License 2.0 分发，许可证文本随 Wrapper JAR 提供。Create 和 Create Fly 作为外部依赖，适用各自的许可证。

设计参考精妙核心的 [MountedStorageData](https://github.com/P3pp3rF1y/SophisticatedCore/blob/1.21.x/src/main/java/net/p3pp3rf1y/sophisticatedcore/compat/create/MountedStorageData.java)。
