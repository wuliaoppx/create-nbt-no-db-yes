# Create:NBT No！DB Yes！· 矿车装配存储

Create:NBT No！DB Yes！是 Create 附属模组。用扳手拾取矿车装配后，物品只用 UUID 引用装配。UUID 本体占 16 字节，Forge 1.20.1 版放在物品的 `tag` 里，较新版本放在 `minecraft:custom_data` 组件里。原有的自定义名称等信息继续保留。完整装配数据另存为世界目录下 `data/cart_vault/` 里的 `.nbt` 文件，主世界、下界和末地共享该世界的记录。

| 加载器 | Minecraft | 前置模组 | Java |
| --- | --- | --- | --- |
| Forge 47.4.32 | 1.20.1 | [Create 6.0.8](https://modrinth.com/mod/create/version/8amzvn9x) | 17 |
| NeoForge 21.1.268 | 1.21.1 | [Create 6.0.10](https://modrinth.com/mod/create/version/UjX6dr61) | 21 |
| Fabric Loader 0.19.2 | 26.1.2 | [Create Fly 26.1.2-6.0.9-4](https://modrinth.com/mod/create-fly/version/wV5IQLKg) | 25 |

把对应的 Create:NBT No！DB Yes！JAR 和前置模组放进 `mods`。单人游戏装在客户端。多人游戏建议服务端和客户端安装同一构建，存档读取与写入由服务端处理。

**同一 Minecraft 版本升级到 0.2.1**：关服后替换旧 JAR，保留整个存档。0.1.0 和 0.2.0 的 UUID 及文件布局不变，无需转换。拾取前请留一个空背包格。

## 存档行为

- 满包时拒绝拾取，不把装配扔到地上。三端在写入时都检查 NBT 深度、单个键或值的 65,535 字节 modified UTF-8 上限、512 MiB 读取预算、方块和挂载库存/流体。检查或写盘失败时保留原车，不再交付可能不完整的内嵌物品。交付确认后才移除原车。
- 满包检查发生在 Create 停止装配之前。写盘失败时，Create 可能已经重置钻头工作进度等瞬时状态。保留车辆和货物不保证还原这些进度，也无法撤销其他模组已执行的操作。
- 手持和固定发射器在铁轨上放置时，先核对方块、位置、储存类型和内容。矿车入世、挂载、装配入世全部成功才扣一件。失败会清理本次临时实体并保留物品。兼容的旧内嵌物品优先使用内嵌数据，再次拾取时转换为 UUID。移动发射器仍受上游补货规则限制，两个独立 UUID 不会合并补货。
- 每个 UUID 对应一份 GZIP 压缩的 NBT。临时文件与目标文件位于同一目录，文件强制刷盘、原子移动后才交付引用，无需 SQL 服务。声明支持 POSIX 的文件系统还会同步目录项。Windows 的标准 Java 文件接口无法同步目录项，不能保证突然断电时新文件一定保留。物品保存与外置记录不构成跨文件事务。
- 备份或迁移世界时保留 `data/cart_vault/`。把 UUID 物品单独导出到另一个世界或服务器会丢失其数据来源。卸载前应在已安装模组的世界内放出这些装配。
- 跨 Minecraft 大版本升级前，先在原版本放出需要迁移的 UUID 矿车装配。外置记录保存的是对应版本的 Create 装配 NBT，记录内容不经过原版物品的数据升级流程。
- 放置后保留记录，以支持物品副本和存档回滚。长期反复拾取会积累历史记录，当前版本没有自动清理。
- 主要减少物品随玩家背包、容器和掉落物保存或同步时携带的数据。拾取与放置会发生压缩写入和读取。装配成为世界实体后仍由 Create 或 Create Fly 保存与同步，超大型装配仍可能触及上游的实体同步限制。

## 装配缓存

缓存保存压缩后的 GZIP 字节。0.2.1 起，长度未知的写入只占用空闲预算，超大写入或中途失败不会挤掉已有的有效记录。空间紧张时，小记录可在写入成功后用完整缓冲替换旧记录，其他记录可在后续完整读盘时进入缓存。命中时不打开文件，仍需解压和还原装配。拾取校验、压缩、落盘和放置还原均在服务端同步执行，大型装配可能导致卡顿。

所有活动存档共享默认 **10 MiB** 的缓存预算，各存档的条目按会话隔离。最后访问超过 **10 分钟**的条目过期，预算用尽时优先释放最久未访问的条目，放不下的记录直接走文件流。预算计入缓存及采集缓冲的分配容量和估算管理开销。Java 解压和生成装配的临时内存另计。可以添加 JVM 参数 `-Dcart_vault.cacheMiB=0` 关闭缓存，或把 `0` 换成所需的正整数 MiB。

停服或退出单人世界时清空对应缓存。运行期间命中缓存时不会检查外置文件是否已被替换，手动修复或恢复 `data/cart_vault/` 中的记录应在关服后进行。

## 在 1.21.1 检查物品 NBT

手持用扳手拾取的矿车装配，在有命令权限的游戏内运行 `/data get entity @s SelectedItem`。新物品的 `components` 里会出现 `"minecraft:custom_data": {cart_vault: [I; …]}`，并移除 `create:minecart_contraption_data`。要单独查看 UUID，可运行 `/data get entity @s SelectedItem.components."minecraft:custom_data".cart_vault`。

`/data get entity @s` 输出整个玩家实体的数据，包含背包、配方书及其他字段。检查物品大小时请指定 `SelectedItem`。

## 排查不能放置的物品

1. 保留手中物品，记下 UUID 和日志中的报错。如果缺少方块、物品、流体或挂载类型，先恢复对应版本的前置或附属模组。严格校验可能拒绝会丢失内容的旧记录或非标准第三方编码。
2. 使用 Python 3.10+ 在关服后的存档或备份上运行只读检查。`--uuid` 可用标准 UUID，或原样传四个带符号整数。省略该参数会扫描全部记录。

   ```text
   python tools/inspect_vault.py "世界目录" --uuid "[I;1,-2,3,-4]" --check
   ```

   `--check` 检查 GZIP、根类型标记及基本长度，不能验证完整 NBT 结构、Create 解码结果或是否仍有物品引用。工具不会删除文件。
3. 文件缺失或损坏时先备份当前世界，再从同一存档的可靠备份还原对应的 `data/cart_vault/<UUID>.nbt`，重启后重试。仅凭 UUID 不能重建内容。不要按文件时间或当前在线玩家的背包清理记录。

## 从源码构建

在对应的 Forge、NeoForge 或 Fabric 工程目录运行 `gradlew.bat build`。构建产物在各自的 `build/libs/`。Linux 或 macOS 使用 `./gradlew build`。安装 Forge 版时使用没有 `-unobfuscated` 后缀的 JAR。

三个工程的 `build` / `check` 都会运行共享 `storageTest`。游戏验证单独执行，不要安装带 `gametest`、`smoke` 或 `unobfuscated` 的测试或开发包。

### 隔离回归

在仓库根目录使用 Python 3.10+。分别设置 `JAVA17_HOME`、`JAVA21_HOME`、`JAVA25_HOME`，单端运行也可只设置相应的 `JAVA_HOME`。路径指向 JDK 根目录。Forge 需用安装器准备 47.4.32 服务端；Fabric 需已按许可准备好 Loader 0.19.2 服务端、原版服务端包及库。指定对应的原版 Create 发布包和 Create Fly 专用服包。

```text
python tools/verify.py neoforge
python tools/verify.py forge --forge-server "Forge测试服目录" --forge-create "create-1.20.1-6.0.8.jar"
python tools/verify.py fabric --fabric-server "Fabric测试服目录" --fabric-create "create-fly-26.1.2-6.0.9-4-server.jar"
```

也可用 `all` 后接上述四个参数。NeoForge 可选 `--neo-create` 指向本地 6.0.10 包。脚本只在 `build/verification/` 下的新目录启动测试世界，保留日志，结束后移除临时世界。测试会主动注入实体拒绝、异常、写入失败和损坏数据，须以最终断言和进程状态共同判断。

Forge 版 Create 6.0.8 内嵌依赖使用 SRG 名称，直接在开发映射下运行 `runGameTestServer` 可能在进入测试前就失败。脚本在本地组装 SRG 环境，只向发布包副本添加重映射测试类和结构，并比对所有生产条目。NeoForge 走官方 GameTest 开发启动器。Fabric 使用正式包和独立测试模组，同时核对检查点数量、成功和失败标记，不能只看 Java 退出码。

## 许可证

Create:NBT No！DB Yes！的源码和文档采用 [MIT 许可证](LICENSE)。仓库中的 Gradle Wrapper 脚本和 JAR 依原有的 Apache License 2.0 分发，许可证文本随 Wrapper JAR 提供。Create 和 Create Fly 作为外部依赖，适用各自的许可证。

设计参考精妙核心的 [MountedStorageData](https://github.com/P3pp3rF1y/SophisticatedCore/blob/1.21.x/src/main/java/net/p3pp3rf1y/sophisticatedcore/compat/create/MountedStorageData.java)。
