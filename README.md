# Create:NBT No！DB Yes！· 矿车装配存储

Create:NBT No！DB Yes！是 Create 附属模组。用扳手拾取矿车装配后，物品只用 UUID 引用装配。UUID 本体占 16 字节，Forge 1.20.1 版放在物品的 `tag` 里，较新版本放在 `minecraft:custom_data` 组件里。原有的自定义名称等信息继续保留。完整装配数据另存为世界目录下 `data/cart_vault/` 里的 `.nbt` 文件，主世界、下界和末地共享该世界的记录。

| 加载器 | Minecraft | 前置模组 | Java |
| --- | --- | --- | --- |
| Forge 47.4.32 | 1.20.1 | [Create 6.0.8](https://modrinth.com/mod/create/version/8amzvn9x) | 17 |
| NeoForge 21.1.268 | 1.21.1 | [Create 6.0.10](https://modrinth.com/mod/create/version/UjX6dr61) | 21 |
| Fabric Loader 0.19.2 | 26.1.2 | [Create Fly 26.1.2-6.0.9-4](https://modrinth.com/mod/create-fly/version/wV5IQLKg) | 25 |

把对应的 Create:NBT No！DB Yes！JAR 和前置模组放进 `mods`。单人游戏装在客户端。多人游戏建议服务端和客户端安装同一构建，存档读取与写入由服务端处理。

**同一 Minecraft 版本升级到 0.2.6**：关服，备份整个世界，再替换旧 JAR。0.1.0 到 0.2.6 的 UUID 和文件布局不变，无需批量转换。新版会拒绝部分无法完整恢复或无法安全拆车的记录，不会自动改写原文件。详见 [更新说明](CHANGELOG.md)。

## 拾取前先检查

- 留一个空背包格。箱式矿车请先打开并清空**底车自己的箱子**，装配上的木桶和箱子不需要清空。轴承还带着子装配时，请先拆下子装配；空轴承可以拾取。
- 0.2.2 开始保存熔炉矿车剩余的燃烧时间，不恢复原推动方向。旧记录没有燃烧时间，不能补回已经消耗的燃料。
- 调低储罐或物品仓容量前，建议先在原配置下放出并拆卸旧装配。普通储罐即使只有少量液体，若车载容量大于拆车后能容纳的容量，也会拒绝恢复，以免途中注液后丢失。遇到容量不兼容，请恢复原配置后重试。
- 0.2.3 会在拆车前检查实际世界高度、稳定轴承子装配和实时储罐/物品仓容量。若在途装配无法完整落地，移回安全高度或恢复原容量后再拆。

## 存档行为

- 满包时拒绝拾取，不把装配扔到地上。三端在写入时都检查 NBT 深度、单个键或值的 65,535 字节 modified UTF-8 上限、512 MiB 读取预算、方块和挂载库存/流体。检查或写盘失败时保留原车，不再交付可能不完整的内嵌物品。交付确认后才移除原车。
- 满包检查发生在 Create 停止装配之前。写盘失败时，Create 可能已经重置钻头工作进度等瞬时状态。保留车辆和货物不保证还原这些进度，也无法撤销其他模组已执行的操作。
- 0.2.4 拾取时先确认扳手物品和 UUID 引用已交付，再分离并移除装配。实体移除回调失败时按世界实体注册状态有限重试；Fabric 若装配清理重试耗尽，会撤销刚交付的引用并拒绝本次拾取，避免引用与仍挂载的原装配同时存在。
- 0.2.5 在离场回调同步清空背包中唯一 UUID 引用时，会在玩家背包仍有空位的条件下从独立快照恢复，避免实体已移除但玩家失去唯一载荷引用。
- 0.2.6 世界保存保留运行中机械手完整背包。危险箱式底车、双车联结装配和未挂接的轴承子装配也会参与安全预检，防止掉落、误断联或遗留子装配。
- 手持和固定发射器放置前会核对方块、位置、移动行为及挂载库存。消耗物品前再次检查来源物品、矿车、装配和乘骑关系。如果生成被拒、底车被移除或原槽物品被换走，本次放置会撤销临时实体，不消耗原物品，也不把装配拆成方块。其他模组主动移动的物品不会被搬回原槽。
- 0.2.3 冷读后会重新发现便携式流体接口、清除与旧世界坐标绑定的已完成块破坏等待标记，并保留进行中的破坏进度。潜影盒、收纳袋、工具箱筛选/库存及无线遥控器链接样品也会递归核对。
- 兼容的旧内嵌物品优先使用内嵌数据，再次拾取时转换为 UUID。移动发射器等虚拟调用可能没有可核对的实际槽位，仍受上游补货规则限制，两个独立 UUID 不会合并补货。
- 每个 UUID 对应一份 GZIP 压缩的 NBT。临时文件与目标文件位于同一目录，文件强制刷盘、原子移动后才交付引用，无需 SQL 服务。声明支持 POSIX 的文件系统还会同步目录项。Windows 的标准 Java 文件接口无法同步目录项，不能保证突然断电时新文件一定保留。物品保存与外置记录不构成跨文件事务。
- 备份或迁移世界时保留 `data/cart_vault/`。把 UUID 物品单独导出到另一个世界或服务器会丢失其数据来源。卸载前应在已安装模组的世界内放出这些装配。
- 跨 Minecraft 大版本升级前，先在原版本放出需要迁移的 UUID 矿车装配。外置记录保存的是对应版本的 Create 装配 NBT，记录内容不经过原版物品的数据升级流程。
- 放置后保留记录，以支持物品副本和存档回滚。长期反复拾取会积累历史记录，当前版本没有自动清理。
- 主要减少物品随玩家背包、容器和掉落物保存或同步时携带的数据。拾取与放置会发生压缩写入和读取。装配成为世界实体后仍由 Create 或 Create Fly 保存与同步，超大型装配仍可能触及上游的实体同步限制。

## 装配缓存

缓存保存压缩后的 GZIP 字节。写入成功或冷读通过校验前，不会为了新记录逐出仍有效的旧记录。空间紧张时，小记录可以在成功后用完整缓冲替换旧条目；大记录只利用空闲预算，否则直接走文件流。命中时不打开文件，仍需解压和还原装配。拾取校验、压缩、落盘和放置还原均在服务端同步执行，大型装配仍可能导致卡顿。

所有活动存档共享默认 **10 MiB** 的缓存预算，各存档的条目按会话隔离。条目连续 **10 分钟**未访问即过期。需要替换时，优先释放最久未访问且没有正在使用的条目。预算计入缓存及采集缓冲的分配容量和估算管理开销。Java 解压和生成装配的临时内存另计。可以添加 JVM 参数 `-Dcart_vault.cacheMiB=0` 关闭缓存，或把 `0` 换成所需的正整数 MiB。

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

   `--check` 检查 GZIP、根类型标记、根名称长度及末尾标记，不能验证完整 NBT 结构、Create 解码结果或是否仍有物品引用。目录枚举失败会报告 `scan incomplete` 并返回非零状态，不代表空存档。工具不会删除文件。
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

也可用 `all` 后接上述四个参数。NeoForge 可选 `--neo-create` 指向本地 6.0.10 包。使用 `--run-label` 区分多轮日志；依赖缓存完整且有效时可加 `--offline`。脚本只在 `build/verification/` 下的新目录启动测试世界，保留日志，结束后移除临时世界。测试会主动注入实体拒绝、异常、写入失败和损坏数据，须以最终断言和进程状态共同判断。只读工具的回归命令为 `python -B -m unittest discover -s tools`。

Forge 版 Create 6.0.8 内嵌依赖使用 SRG 名称，直接在开发映射下运行 `runGameTestServer` 可能在进入测试前就失败。脚本在本地组装 SRG 环境，只向发布包副本添加重映射测试类和结构，并比对所有生产条目。NeoForge 走官方 GameTest 开发启动器。Fabric 使用正式包和独立测试模组。三端均核对具名场景是否各执行一次，另核对 GameTest 总数或 Fabric 的结束标记，不能只看 Java 退出码。

## 许可证

Create:NBT No！DB Yes！的源码和文档采用 [MIT 许可证](LICENSE)。仓库中的 Gradle Wrapper 脚本和 JAR 依原有的 Apache License 2.0 分发，许可证文本随 Wrapper JAR 提供。Create 和 Create Fly 作为外部依赖，适用各自的许可证。

设计参考精妙核心的 [MountedStorageData](https://github.com/P3pp3rF1y/SophisticatedCore/blob/1.21.x/src/main/java/net/p3pp3rf1y/sophisticatedcore/compat/create/MountedStorageData.java)。
