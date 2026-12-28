# Create:NBT No！DB Yes！项目交接

**交接快照：2026-12-28。** 0.3.0 开发版基于 0.2.6，未改变世界记录格式。

## 项目用途

这是 Minecraft Java 版 Create 的附属模组。玩家用扳手拾取矿车装配时，物品保留名称等信息，装配载荷改由 UUID 引用。完整的装配数据，包括方块、移动行为、装配上的挂载库存和流体，保存为 `世界目录/data/cart_vault/<UUID>.nbt`，每条记录使用 GZIP 压缩。Forge 1.20.1 将 UUID 写入物品 NBT 的 `tag`，NeoForge 和 Fabric 将它写入 `minecraft:custom_data` 的 `cart_vault` 字段。

玩家放置物品或固定发射器将其放到轨道上时，服务端读取记录并恢复矿车和装配。主世界、下界和末地共享同一个世界的记录目录。这个设计减少了物品在背包、容器和掉落物中保存及同步的数据量。装配放出后仍由 Create 保存和同步，拾取和放置仍在服务端同步进行。

| 工程 | Minecraft | 加载器 | 对应前置 | JDK |
| --- | --- | --- | --- | --- |
| `forge/` | 1.20.1 | Forge 47.4.32 | Create 6.0.8 | 17 |
| `neoforge/` | 1.21.1 | NeoForge 21.1.268 | Create 6.0.10 | 21 |
| `fabric/` | 26.1.2 | Fabric Loader 0.19.2 | Create Fly 26.1.2-6.0.9-4 | 25 |

源码和文档采用 MIT 许可证。平台依赖、安装和玩家操作见 [README](README.md)，许可证见 [LICENSE](LICENSE)。

## 代码从哪里读

| 职责 | 入口 |
| --- | --- |
| 记录写入、按 UUID 读取、服务端会话关闭 | 三端共用 [CartStore.java](common/src/main/java/io/github/cartvault/storage/CartStore.java)。缓存和 NBT 边界辅助类同目录。 |
| 扳手回收、手持及固定发射器放置 | Forge 与 NeoForge 共用 [CartTransfer.java](common/src/create/java/io/github/cartvault/create/CartTransfer.java)，Fabric [CartVault.java](fabric/src/main/java/io/github/cartvault/fabric/CartVault.java) 和 [CartPlacement.java](fabric/src/main/java/io/github/cartvault/fabric/CartPlacement.java)。对应平台的 `mixin/` 接入 Create 或 Create Fly。 |
| 装配解码与数据校验 | Forge 与 NeoForge 从 [CartPayloads.java](common/src/create/java/io/github/cartvault/create/CartPayloads.java) 进入 `ContraptionChecks` 和 `MountedChecks`。Fabric 从 [CartPayload.java](fabric/src/main/java/io/github/cartvault/fabric/CartPayload.java) 进入 `StructureChecks`。 |
| 拆车前预检 | 三端使用 `LandingChecks` 预估世界坐标和实际朝向，用 `MultiblockSafety` 检查变换后的控制器落点及实时库存、液量。可从 [共享 LandingChecks.java](common/src/create/java/io/github/cartvault/create/LandingChecks.java) 读起。 |
| 测试和只读排查 | [verify.py](tools/verify.py) 调度三端隔离服，两个 Forge 系的场景位于各自 `src/gameTest/`，Fabric 探针位于 `fabric/verification/`。共享存储测试入口是 [CartStoreTest.java](common/src/test/java/io/github/cartvault/storage/CartStoreTest.java)。[inspect_vault.py](tools/inspect_vault.py) 检查文件与 GZIP 外层。 |

## 接手时要守住的数据边界

- **拾取顺序。** 先检查背包空间、底车及轴承，校验编码结果并写入外置记录，核实引用物品已交付后再移除原车。写盘失败时车和货应留在现场。Create 的序列化入口可能已停止移动行为，瞬时工作进度可能重置。扩大失败恢复范围时需单独验证。
- **放置顺序。** 先校验载荷，再生成并挂载临时实体，最后复核来源槽、乘骑关系和落地条件。扣件前失败应清理临时实体，并拦住回滚过程中的拆车。兼容旧内嵌物品的原流程。比较物品时要保住组件、位置、数量和编解码结果，避免为放行正常物品而跳过无关组件。
- **记录寿命。** 记录经同目录临时文件写入、文件刷盘和原子移动。记录写入与玩家物品保存各自提交。放置后保留记录，以支持物品副本和存档回滚。当前没有自动回收机制，清理前也无法靠只读工具判断引用是否仍存在。
- **缓存与备份。** 缓存保存压缩字节，默认共享 10 MiB、按存档会话隔离，闲置 10 分钟后过期。编辑或恢复记录前先关服并备份整个世界。跨 Minecraft 大版本迁移前，在原环境中放出装配。UUID 本身只能定位文件，无法恢复缺失内容。
- **拒绝有损的旧数据。** Fabric 旧记录若同时写有机械手主手和完整库存，两侧冲突时保留物品及原文件，结合可信备份核实。容量不兼容时恢复原配置或在旧配置下卸货。已经在途的多方块装配，可开回安全高度或换回可用朝向后重试。

## 0.3.0 验证状态

- 三端修复轴承首次挂接失败、子装配移远 12 格后漏检。只查询当前世界已加载实体，不加载额外区块。
- 存储测试新增分批刷新、整块 64 KiB 写入和大记录预热、部分读取与解码失败检查。Fabric 临时移走文件的热读场景先失败，改用原写入句柄读取不完整缓冲后通过。
- `build/verification/r030-final-{forge,neoforge,fabric}/`：Forge 123/123、NeoForge 139/139、Fabric 221 项具名检查通过。Python 工具 5/5。
- `build/verification/v0.3.0/`：Fabric 0.2.1 写入（PID 23008），0.3.0 恢复（PID 26208），双层 UUID、11 个绿宝石和 17 个命名钻石一致。

## 0.2.6 历史验证状态

本轮在实体持久化保存时将运行中机械手模拟玩家的完整库存写入 contraption 块数据。若当前玩家实例尚未初始化，则先隔离现存块数据，避免随后的懒加载删除被序列化的 Inventory。危险高度的箱式底车在三类移除路径保留自身库存；双车 Create 联结在任一侧装配无法安全落地时保留连接；拾取、拆卸重入和首次被取消挂接的活轴承 child 都经过专项检查。

| 已完成的验证 | 结果与证据 |
| --- | --- |
| Forge 隔离服 | 123/123 GameTests 通过，覆盖运行库存连续实体存档、箱车三类移除、双车联结和重入；见 [Forge 日志](build/verification/release026-final-online/forge-server.log)。 |
| NeoForge 隔离服 | 139/139 GameTests 通过，覆盖同组场景；见 [NeoForge 日志](build/verification/release026-final-neoforge/neoforge-build.log)。 |
| Fabric 隔离服 | 221 个具名 smoke 检查及 8 个诊断探针通过；见 [Fabric 日志](build/verification/release026-final-fabric/fabric-server.log)。 |
| Python 工具 | `python -B -m unittest discover -s tools`，5/5 通过。 |
| Fabric 跨 JVM 冷恢复 | 0.2.1 写入后由 0.2.6 在另一 JVM 恢复，嵌套载荷 UUID 与内容相符；PID 12844、21752。见 [写入日志](build/verification/v0.2.6/restart-record.log) 与 [恢复日志](build/verification/v0.2.6/restart-recover.log)。 |
| 发布包 | 三个 production JAR 与本地 [SHA-256 清单](build/release/0.2.6/SHA256SUMS.txt)匹配；验证摘要见 [VERIFICATION.txt](build/release/0.2.6/VERIFICATION.txt)。 |

独立审计确认仍存在第三方回调把唯一引用移到当前玩家背包之外的边界。其它本轮列出的新风险均有对应修复和回归覆盖。

## 0.2.5 历史验证状态

本轮为三端的拾取事务保留独立引用快照。同步离场回调清空当前玩家中唯一 UUID 引用时，若背包仍有空位，实体移除后从快照恢复到原空槽或可用空位，不覆盖回调替代物品。外部回调若把引用移到其他玩家、容器、维度或掉落实体，或填满当前背包，无法仅靠当前 Inventory 全局判断/恢复；保证限定在可扫描且可用的当前玩家背包范围。

| 已完成的验证 | 结果与证据 |
| --- | --- |
| Forge 隔离服 | 112/112 GameTests 通过，含离场回调引用恢复与引用堆叠归一化；见 [Forge 日志](build/verification/pickup-reference-recovery-forge-online/forge-server.log)。 |
| NeoForge 隔离服 | 126/126 GameTests 通过，含同组故障注入；见 [NeoForge 日志](build/verification/pickup-reference-recovery-neoforge/neoforge-build.log)。 |
| Fabric 隔离服 | 197 个具名 smoke 检查及 8 个诊断探针通过，以唯一 `CART_VAULT_SMOKE_PASS` 收尾；见 [Fabric 日志](build/verification/pickup-reference-recovery-fabric/fabric-server.log)。 |
| Python 工具 | `python -B -m unittest discover -s tools`，5/5 通过。 |
| Fabric 跨 JVM 冷恢复 | 0.2.1 写入后由 0.2.5 在另一 JVM 恢复，嵌套载荷 UUID 与内容相符；PID 12300、24724。见 [写入日志](build/verification/v0.2.5/restart-record.log) 与 [恢复日志](build/verification/v0.2.5/restart-recover.log)。 |
| 发布包 | 三个 production JAR 与本地 [SHA-256 清单](build/release/0.2.5/SHA256SUMS.txt)匹配；验证摘要见 [VERIFICATION.txt](build/release/0.2.5/VERIFICATION.txt)。 |

Forge/NeoForge 每次验证执行 Gradle `build`，共享 `CartStore` 测试通过。最终发布 JAR 直接用于隔离服回归。

## 0.2.4 历史验证状态

本轮修复三端扳手拾取的移除异常边界：Forge/NeoForge 先断开已交付载荷的装配，再用世界实体管理器的注册状态确认移除，并有限重试 Create 回调；Fabric 也有限重试，若装配两次仍未离场则中止 Create 后续移车、回滚刚交付的 UUID 引用并保留原 mounted pair。三端拆乘异常都精确撤销本次引用并保住原挂载组合；不能确认原实体离场时，不撤销唯一可恢复载荷。装配在序列化阶段已执行 actor-stop，正式移除不再重复调用。

| 已完成的验证 | 结果与证据 |
| --- | --- |
| Forge 隔离服 | 111/111 GameTests 通过，含拆乘事件异常、实体离场异常、actor-stop 单次调用和引用堆叠归一化；见 [Forge 日志](build/verification/pickup-normalization-final-forge-online/forge-server.log)。 |
| NeoForge 隔离服 | 125/125 GameTests 通过，含同组故障注入及引用堆叠归一化；见 [NeoForge 日志](build/verification/pickup-normalization-final-neoforge/neoforge-build.log)。 |
| Fabric 隔离服 | 196 个具名 smoke 检查及 8 个诊断探针通过，以唯一 `CART_VAULT_SMOKE_PASS` 收尾；含重入 actor-stop 保护、连续两次实体移除失败、引用回滚、原 pair 保持挂接、伪装 UUID 普通物品保护、复制与堆叠引用归一化；见 [Fabric 日志](build/verification/pickup-normalization-final-fabric2/fabric-server.log)。 |
| Python 工具 | `python -B -m unittest discover -s tools`，5/5 通过。 |
| Fabric 跨 JVM 冷恢复 | 0.2.1 写入后由 0.2.4 在另一 JVM 恢复，嵌套载荷 UUID 与内容相符；PID 25648、6292。见 [写入日志](build/verification/v0.2.4/restart-record.log) 与 [恢复日志](build/verification/v0.2.4/restart-recover.log)。 |
| 发布包 | 三个 production JAR 与本地 [SHA-256 清单](build/release/0.2.4/SHA256SUMS.txt)匹配；验证摘要见 [VERIFICATION.txt](build/release/0.2.4/VERIFICATION.txt)。 |

Forge/NeoForge 每次验证执行 Gradle `build`，共享 `CartStore` 测试也通过。最终发布 JAR 直接用于上述隔离服回归。

## 0.2.3 历史验证状态

本版集中处理三端的冷读恢复、嵌套库存校验、轴承 child 递归拆车预检和危险实体移除。NeoForge 的第二轮审查还补上 `stall=false` breaker 等待清除以及 nested child 的 `disassemble`/`stopRiding`/`discard`/`kill` 根链保护；Forge 和 Fabric 同步采用根装配检查。水平轴承 child 罐补上半转后容量检查和 live fluid storage 路由。最初复现见 [0.2.2 深度审计](build/audit22/审计报告-0.2.2.md)。

| 已完成的验证 | 结果与证据 |
| --- | --- |
| Forge 隔离服 | 最终同源码回归 103/103 GameTests，见 [Forge 日志](build/verification/final-forge-20261225/forge-server.log)。 |
| NeoForge 隔离服 | 最终同源码回归 117/117 GameTests，见 [NeoForge 日志](build/verification/final-neoforge-20261225/neoforge-build.log)。 |
| Fabric 隔离服 | 最终同源码回归 188 个具名通过标记，并以唯一 `CART_VAULT_SMOKE_PASS` 收尾，见 [Fabric 日志](build/verification/final-fabric-20261225/fabric-server.log)。 |
| Fabric 旧 deployer 记录 | 0.2.1 stale-hand/empty-inventory 夹具在手持和发射器路径都安全拒绝，原记录 SHA-256 不变；见 [兼容回放日志](build/verification/handoff-compat-20261225b/fabric-server.log)。 |
| Python 工具 | 只读 NBT 工具回归 5/5。 |
| Fabric 固定存储接口 | 两种摆放顺序和写盘失败后重试均为收货 16 个、拆车 33 个铁锭，合计等于原有的 49 个。重试成功后，旧接口引用取出和插入均为 0。[常规](build/fix23/live/run-h2htwonp/live.log#L99) · [反序](build/fix23/live/run-h2htwonp/liveReverse.log#L99) · [失败后重试](build/fix23/live/run-h2htwonp/liveRetry.log#L106) |
| Fabric 模拟玩家 | 当时的候选 JAR 在有、无 Fabric API 的两套专服各通过 5 个场景，走服务端交互包处理。测试玩家由探针控制。[有 API](build/fix23/opt/candidate23/api.log) · [无 API](build/fix23/opt/candidate23/noapi.log) |
| 存储与工具 | `fix23-f` 已运行共享存储测试，含同一 UUID 重复准入的回归。只读检查工具另有 5 个 Python 单测通过。[存储测试输出](build/verification/fix23-f/neoforge-build.log#L15) · [工具测试](tools/test_inspect_vault.py) |

Fabric **0.2.1 → 0.2.3** 两个独立 JVM 的 UUID 和嵌套货物恢复已通过，最终进程 PID 17012、7016；见 [写入日志](build/verification/v0.2.3/restart-record.log) 与 [恢复日志](build/verification/v0.2.3/restart-recover.log)。本轮使用 `build/v22-core/check.py` 逐端重建并复验三端；最终源码包含 root-walk、一次性拆卸许可与水平轴承 child 罐路由修改。

### 深度复查记录

曾列为待办的问题均已落实到实现与对应隔离测试。独立审查另外发现 NeoForge 冷读 false-stall 与直接 OCE 移除旁路，以及三端共有的稳定轴承 child 拆卸/脱乘/移除和安全拆卸后的二次预检问题；均已补保护和具名测试，并纳入最新全量回归。

1. **轴承子装配越界。** 三端递归预检父子装配边界和子多方块存储；越界时保留带货 mounted tree，回到安全高度可卸载。
2. **双矿车扳手解联。** Forge 入口预检覆盖双端与链路场景；外部模组自定义连接和库存回调不在保证范围内。[复现片段](build/fix23/coupling/fixture.java)
3. **嵌套容器样品。** 三端比较潜影盒、Bundle/收纳袋、工具箱及 Create 无线控制器链接库存中的样品、槽位与数量。
4. **压路机重力方块等待。** 使用真实钻头和压路机测试十刻等待冷读；清除无活动 BreakingPos 的旧坐标，并保持进行中的工作位置和进度。
5. **水平轴承子罐半转。** Forge、NeoForge 和 Fabric 分别覆盖 drain、empty、fill；断言落地四个 tank、唯一 controller 和准确总液量。

## 开发和验证

Windows 工作区为 `E:\DSH第二工作区`。项目目录 `Create  no NBT yes DB` 在 `Create` 后有两个空格。各平台进入各自目录运行 `gradlew.bat build`，产物在对应 `build/libs/`。Linux 或 macOS 使用 `./gradlew build`。`build` 和 `check` 都执行共享 `storageTest`。

隔离服从仓库根目录启动，需要 Python 3.10+ 和对应 JDK。以下路径参数指向独立测试服及前置 JAR，需替换示例占位符。

```powershell
python -B -m unittest discover -s tools
python tools/verify.py neoforge --run-label handoff-neo
python tools/verify.py forge --forge-server "Forge测试服目录" --forge-create "Create 6.0.8 JAR" --run-label handoff-forge
python tools/verify.py fabric --fabric-server "Fabric测试服目录" --fabric-create "Create Fly 6.0.9-4 专用服 JAR" --run-label handoff-fabric
```

设置 `JAVA17_HOME`、`JAVA21_HOME`、`JAVA25_HOME` 指向 JDK 根目录。NeoForge 可用 `--neo-create` 指定本地 Create 包。只有依赖齐全才用 `--offline`，这台机器此前 Forge 需要在线构建。用新 `--run-label` 保存每次日志。通过条件包括场景断言、数量或结束标记，以及进程退出状态。Forge 用正式 SRG 环境和带验证类的临时包，NeoForge 用 GameTest 开发启动器，Fabric 用正式包和独立探针。脚本在临时世界执行实体移除、写入失败等场景，日常服只应安装正式 JAR。

本机已经配置好的便捷入口是 [check.py](build/v22-core/check.py)。它使用本机 Zulu、Gradle 和测试服路径，换机器先核对路径。`build/` 里的日志、探针和快照被 Git 忽略，换工作区或交接给别人时需随文档单独保留。0.2.3 修改前的未提交 0.2.2 源码在 [基线快照](build/fix23/base/)，适合区分两轮改动。不要用 Git 回退指令覆盖当前工作树。

## 0.2.6 收尾状态

1. 0.2.6 最终三端回归（Forge 123、NeoForge 139、Fabric 221 + 8 probes）、Python 工具 5/5 和 Fabric 0.2.1→0.2.6 跨 JVM 冷恢复均通过。隔离用例外不覆盖任意第三方移走玩家当前背包中唯一 UUID 的行为。
2. `build/release/0.2.6/` 只含三份 production JAR，SHA-256 清单对应最终构建。保留 [0.2.5 归档](build/release/0.2.5/)、[0.2.4 归档](build/release/0.2.4/)、[0.2.3 归档](build/release/0.2.3/) 与 [0.2.2 归档](build/release/0.2.2/)。
3. 用户已授权提交并推送 GitHub；不创建 GitHub Release，不部署到日常世界。
