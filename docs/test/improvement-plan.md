# WolfMQ 多维度测试改进计划

> 测试实践 · 计划 · 2026-12-21 · 来源：[头脑风暴](brainstorm/README.md) · 基线 HEAD `015763175`

目的：把头脑风暴里找出的债务与缺口排成可执行的计划。按十三个维度定目标，分五个阶段，每个任务带编号、规模和验收。

口径与假设：

* 基线数字来自[实践全景](brainstorm/wolfmq-testing-practice-map.md)，基线是 HEAD `015763175` 加工作区未提交的 `test/architecture`、`test/integration` 与多数基准。
* 节奏按阶段不按日期。规模：S 半天内，M 一到三天，L 一周以上，按一个人加 AI 辅助估。
* 动生产代码的任务单独标「生产」，其余只动测试与构建配置。
* 新工具、新设计先在仓库外的临时项目里验证，再搬进来。

## 结论

1. **顺序是：先让已有的跑起来，再还判据与接缝的债，再补契约与故障，最后上度量与门禁。** 现在最缺的不是测试数量，是触发、确定性和判据。
2. **第一步是止损。** 架构守护、进程内集成、大半基准都还没提交，一次误删就没了。
3. **CI 有一个硬前置。** wolf 系列构件在 Maven Central 上是 404，本机用的是本地安装的。在它们能被远程解析之前，自动触发只能先在本机做。
4. **契约测试先覆盖已接线的实现。** `MmapCheckpointStore`、`RocksdbCheckpointStore`、`CloudConsumeQueue`、`RocksdbConsumeQueue` 在主代码里零引用，拿契约测试当它们接线前的验收标准。
5. **每项独立提交，带上前后的数字。** 计划里的验收全部能用命令量出来，命令在附录。

## 一、目标

状态沿用实践全景：✓ 做到　◐ 做到一半　✗ 缺口或债务

| 维度 | 现状 | 目标 | 怎么量 |
|---|---|---|---|
| D0 判据 | ◐ 68 个 `constructor_ShouldXxx`，520 处 `assertNotNull(单个变量)`，247 处 `assertDoesNotThrow`，113 个 `*NotThrow*` 方法；`PubTest` 吞异常 | 恒真断言清零；"只断言不抛异常"减半；e2e 不吞异常，断言不在监听器里 | grep 计数，进棘轮 |
| D1 层次 | ◐ 集成与 e2e 默认不跑，没有 CI | 单测与架构守护每次推送自动跑；进程内集成每次推送自动跑；e2e 一条命令跑，每日一次 | 触发记录；报告里的用例数 |
| D2 设计技术 | ◐ 业务模块参数化为 0，边界靠手工展开 | 三处边界矩阵参数化；三个编解码类有性质测试；线格式有黄金样例 | `@ParameterizedTest` 计数；性质用例数 |
| D3 替身与接缝 | ✓ 没有时间接缝；32 个线程循环；夹具三个零引用 | 过期与超时逻辑注入时钟；分发家族的循环拆出可调用的单步；`Await` 进 `common/testing`；装配收拢到夹具 | 主代码无接缝的 sleep 处数；适配型提交数 |
| D4 环境真实度 | ◐ 只在 macOS 单机上跑 | 同一套单测与集成在 Linux 上跑；夹具默认值对齐生产装配有守卫 | CI 结果；对齐用例 |
| D5 时间与并发 | ✗ `Thread.sleep` 31 处，13 个文件 | 等后台线程的固定 sleep 清零，只留测 sleep 语义本身的 | grep 计数；连续多轮无抖动 |
| D6 故障 | ◐ 文件级注入一处成体系，物理故障为零 | `test/stability` 首批落地：四个崩溃点强杀后重启、写失败、浸泡 | 用例数；发现并修复的缺陷 |
| D7 性能 | ◐ 12 个基准，人工归档，没有门槛 | 全部提交；结果落盘；关键基准有回归判定 | 已提交基准数；比对脚本 |
| D8 过程 | ◐ 57 个 `fix` 里 7 个同时改了测试 | 修复带回归测试成为约定；月度统计 | git log 统计 |
| D9 守护 | ✓ 双向棘轮与装配快照，未提交 | 提交；已知违规只减不增；`knownGap` 转正或写明保留理由 | 清单条数 |
| D10 度量 | ✗ 没有 | JaCoCo 全模块出报告；PIT 先覆盖纯逻辑包；弱断言进棘轮 | 报告；基线文件 |
| D11 规模与隔离 | ◐ `/tmp` 写死路径四处，空跑也成功，SNAPSHOT 依赖，孤儿 class | 全部清零；入口命令校验报告数 | grep；构建可复现 |
| D12 组织与 AI | ◐ 没有测试约定文档 | 一页约定，一张评审清单，AI 写测试的规则 | 文档存在且有入口 |

## 二、排序原则

1. **先让已有的跑起来。** 没有触发的测试是文档。
2. **风险定先后。** 关系到丢消息的契约、恢复、不变量排在命名与整洁前面。
3. **先量后还。** 债已经数出来了，做成棘轮，只许向好。
4. **接缝先于测试。** 时间接缝、可调用的单步、收拢的夹具，这些让后面的测试变容易的事先做。
5. **小步。** 每个任务独立提交，提交说明里写前后数字。

## 三、阶段

任务表的状态一栏初始都是「未开始」，做完改「已完成」。

### 阶段 0：止损与准备

目标：不再丢测试资产，入口统一，工具选型验证掉。不动生产的 Java 代码。

| 编号 | 任务 | 维度 | 规模 | 状态 | 验收 |
|---|---|---|---|---|---|
| 0.1 | 提交未提交的测试资产：`test/architecture`、`test/integration` 的源码与 README，`test/performance` 未跟踪的基准与归档。先确认 integration 红用例的现状，12-18 的记录是分发一条红 | D1 D9 D7 | S | 未开始 | `git status` 下 `test/` 没有未跟踪的源码 |
| 0.2 | 一键入口：根目录加 `Makefile`，目标 `test`（单测加架构守护）、`test-integration`、`test-e2e`、`test-bench`。每个目标跑完校验 surefire 报告里的用例数，防止选跑没匹配到类也显示成功 | D1 D11 | S | 未开始 | 一条命令跑完；匹配数为零时报错 |
| 0.3 | 密闭性清理，测试侧：`DefaultMappedFileQueueTest` 三处 `/tmp/test` 改 `@TempDir`，`KVServiceTest` 的 mock 路径去掉 `/tmp`；删 `store/` 下两个孤儿 class；`BrokerBootstrapSmokeTest` 改用隔离配置；`testng.xml` 补上 `ClusterTest` 与 `PubTest`，或去掉 suite 只用 `-Dtest`；`PubTest` 不再吞异常 | D11 D0 | S | 未开始 | 附录里 D11 的三项归零；`PubTest` 失败会红 |
| 0.4 | 构建配置修整：argLine 合并成一份。12-21 实测确认：根 pom `default-test` execution 的 argLine（`--add-opens` 加 Mockito agent，无 `@{argLine}`）压过 plugin 级配置，store 第 38 行的 `@{argLine}` 覆盖是死配置，从未生效——删除它，把 add-opens 与 agent 收进根 pom 一份配置（将来接 JaCoCo 就在那里加 `@{argLine}` 打头）；`common/pom.xml` 的 junit-jupiter 加 test scope。改完五个模块全绿 | D11 | S | 未开始 | 只剩一份 argLine；全部用例数不变 |
| 0.5 | 工具验证，在临时项目里做：JaCoCo 0.8.16、PIT 1.31.0 与 Mockito 的 javaagent、JDK 25 运行、Java 21 目标字节码这个组合能不能一起工作；jqwik 1.10.2 与 JUnit 平台 6.1.3 兼不兼容 | D10 D2 | S | **已完成**（2026-12-21，`/tmp/junit6-libs-verify`） | 全组合实测通过：jqwik 双引擎同跑（engine SPI 在 Platform 6 下正常加载）、PIT 2/2 突变被杀且能识别 jqwik 引擎的测试、JaCoCo 报告生成、Mockito agent 与 jacoco agent 同 argLine 三测试类全绿 |
| 0.6 | e2e 依赖可解析：`rocketmq-remoting` 的 `5.2.1-SNAPSHOT` 是本地安装的，换成发布版，验证 `DefaultRpcClient` 的兼容性 | D11 | M | 未开始 | 干净机器上 `test/e2e` 能构建 |

工具版本是 2026-12-21 在 Maven Central 查到的最新版。JaCoCo 从 0.8.14 起官方支持 Java 25；PIT 1.31.0 的最低运行时是 Java 17。

全仓测试栈是 **JUnit 6**（junit-bom 6.1.3，platform 与 jupiter 统一版本线，最低 Java 17）。对周边类库的兼容性影响已在临时项目实测：jqwik 1.10.2 与 pitest-junit5-plugin 1.2.3 虽然编译锚在 Platform 5.x 线（1.14.4 与 1.9.2），在 Platform 6.1.3 上实测都能正常工作；pitest-junit5-plugin 名字里的 "junit5" 指 Platform，不要被名字误导。junit-pioneer 2.3.0 及之前是 JUnit 5 线，3.0.0-RC1 起锚 JUnit 6.1.0——等 3.0.0 正式版再评估。jcstress 与 Maven 无关的结论不变。

测试类库的版本管理已落在新建的 `wolf-test-dependencies` BOM（wolf 仓库 `boot/` 下，2026-12-21，未提交）：junit、mockito、testng、archunit、jmh 从 `wolf-utils-dependencies` 移入，jqwik、pitest-junit5-plugin、awaitility、HdrHistogram 新增；jacoco-maven-plugin 0.8.16 以"版本记录"形式管进 dependencyManagement——它是 Maven 插件，BOM 的 import 不带 pluginManagement，接线时仍要在消费方 pom pin 版本。注意一个既有事实：wolfmq 解析到 junit 6.1.3 / mockito 5.24.0，而 wolf 仓库自己的 reactor 因根 pom 的 spring import（junit-bom 6.0.3）先于 BOM 导入生效，解析到 6.0.3 / 5.23.0——这是迁移前就存在的分叉，不是本次引入的。

### 阶段 1：自动触发

目标：已有的测试每次推送都跑。

| 编号 | 任务 | 维度 | 规模 | 状态 | 验收 |
|---|---|---|---|---|---|
| 1.1 | 本机自动触发：pre-push 钩子或定时任务跑 `make test` 与 `make test-integration`。五个模块的单测合计约 38 秒，是 12-21 本机一轮报告的读数，不含编译与进程启动 | D1 D8 | S | 未开始 | 连续两周每次推送都有结果 |
| 1.2 | CI 前置：`wolf-boot-parent`、`wolf-utils-dependencies`、`wolf-common` 的 0.1.1 能被远程解析。发布，或让流水线先构建 wolf | D1 | M | 未开始 | 干净环境 `mvn -q validate` 通过 |
| 1.3 | GitHub Actions：`unit` 在 JDK 21 与 25 上跑单测加架构守护；`integration` 依赖它，跑进程内集成；`e2e` 先留手动触发 | D1 D4 | M | 未开始 | 三个任务有运行记录 |
| 1.4 | 集群拉起器：独立目录、随机端口、等注册完成再放行、跑完关闭。用 `distribution/bin` 的启停脚本，放 `test/e2e/src/main`，沿用 manager 的先例。先在临时项目里验证设计 | D1 D11 | M | 未开始 | e2e 不再依赖手工起好的集群 |
| 1.5 | e2e 的确定性：把 `ThreadUtil.sleep` 的 10 到 40 秒硬等换成条件等待；监听器里的断言挪到消费结束之后；接入 1.4，每夜跑一次 | D5 D0 | M | 未开始 | e2e 耗时下降；连续七轮无抖动 |
| 1.6 | 修复带测试：先统计基线，57 个 `fix` 里有多少在相邻提交里有回归测试；再定约定，月度复盘 | D8 | S | 未开始 | 基线数字入档；次月比例上升 |

### 阶段 2：判据与接缝

目标：处理掉不可能失败的测试，给时间与等待开接缝。

| 编号 | 任务 | 维度 | 规模 | 状态 | 验收 |
|---|---|---|---|---|---|
| 2.1 | 恒真断言清理：68 个 `constructor_ShouldXxx` 逐个处置，删、换成有失败含义的、或并入生命周期测试；`assertNotNull(刚构造的对象)` 一并清 | D0 | M | 未开始 | `constructor_ShouldXxx` 为 0 |
| 2.2 | 弱断言处置：113 个 `*NotThrow*` 方法分两类。生命周期冒烟的，补上状态断言；其余的删。247 处 `assertDoesNotThrow` 同步处理 | D0 | M | 未开始 | 两项数量减半 |
| 2.3 | 等待替换：31 处 `Thread.sleep` 逐个分类，测 sleep 语义的、等后台线程的、制造时间差的。等后台线程的换成条件等待。`Await` 从 `test/integration` 搬进 `common/testing` | D5 | M | 未开始 | 等后台线程的固定 sleep 为 0 |
| 2.4 | **生产** 线程循环拆单步：分发家族的 `CommitListener`、`DecodeService`、`DispatchService`、`AckMerger`，加 `ConsumeQueueFlusher`，把 `run()` 的一轮抽成可直接调用的方法。测试直接调单步，不起线程 | D3 D5 | L | 未开始 | 这五个类可以不起线程测；现有集成测试全绿 |
| 2.5 | **生产** 时钟注入：`OrderLockCleaner`、`ConsumeQueueFlusher` 这类直接取时间做过期判断的，收一个可替换的时钟，默认系统时钟 | D3 D5 | M | 未开始 | 过期逻辑的测试不用真等 |
| 2.6 | **生产** 阻塞重试开接缝：`FileConsumeQueue.enqueue` 里失败后 `ThreadUtil.sleep(1000)` 的重试循环，把等待抽成可注入的策略 | D3 | M | 未开始 | 重试路径的测试在毫秒级跑完 |
| 2.7 | 夹具收拢：测试基类与夹具统一"怎么造一个被测对象"，装配一变只改一处。删 `BlockMock`、`SlotMock`、`ConsumeQueueMock`。`ConfigMock` 的分片数默认对齐生产装配，并加一条测试守住这个对齐 | D3 D4 | M | 未开始 | 再出现 12-18 那样的装配改动时，适配提交是个位数 |
| 2.8 | 命名约定：新测试用行为句式，旧的只在顺手改到时改，不做全量改名 | D0 | S | 未开始 | 写进约定文档 |

### 阶段 3：契约与故障

目标：围绕丢消息，把多实现的一致性与恢复的正确性测住。

| 编号 | 任务 | 维度 | 规模 | 状态 | 验收 |
|---|---|---|---|---|---|
| 3.1 | 契约测试基类，先做已接线的：`CheckpointStore` 的 File 与 Memory，`ConsumeQueue` 的 File 与 Error，`CommitLogLock` 的 Spin 与 Reentrant。一个契约一个抽象测试类，一个实现一个子类。契约语义从接口注释与现有测试归纳。`CommitLogSpinLock` 没有持有者记录，不可重入，而 `CommitLogReentrantLock` 可重入，重入是不是契约的一部分要先定性 | D3 D0 | M | 未开始 | 每个已接线的实现跑同一份契约测试 |
| 3.2 | 契约测试铺到未接线的四个实现：Mmap 与 Rocksdb 的 Checkpoint，Rocksdb 与 Cloud 的 ConsumeQueue。它们是接线前的验收标准，发现的差异逐条定性为缺陷或允许的分叉 | D3 | M | 未开始 | 每个实现的差异清单 |
| 3.3 | 不变量清单与检查器：消息守恒，同一队列有序，确认即可持久，恢复后水位单调，损坏的单元不可读。写成可复用的断言工具 | D0 D6 | M | 未开始 | 集成与稳定性测试都在用 |
| 3.4 | `test/stability` 首批：沿"写入、刷盘、分发、存档"四个点强杀进程再重启，检查不变量；末尾半截写；存档领先或落后于数据；写失败。进程用 `distribution/bin` 的脚本拉起；子进程的类路径要取 `surefire.test.class.path`；先在临时项目里验证 | D6 | L | 未开始 | 至少 10 个用例，接进每夜任务 |
| 3.5 | 浸泡测试：持续写入 30 分钟，周期性核对守恒与延迟 | D6 D7 | M | 未开始 | 一条命令可跑 |
| 3.6 | 参数化：`OffsetCodecTest`、`DefaultMappedFileQueueTest` 的边界组、`ExponentialRetryPolicyTest` 用 `@ParameterizedTest` 重写 | D2 | S | 未开始 | 三处改完，用例数不减 |
| 3.7 | 性质测试：`OffsetCodec`、`ReceiptHandle`、`MessageEncoder` 用 jqwik 写往返性质与蜕变关系 | D0 D2 | M | 未开始 | 三个类各有性质用例 |
| 3.8 | 线格式黄金样例：消息编码的固定字节样例，覆盖 host 长度这类出过错的字段 | D0 | S | 未开始 | 样例入档，有测试守 |
| 3.9 | `knownGap` 处置：`NettyServer.shutdown()` 关监听端口、`ConsumeOrderStore` 注册，两条转正。可能要动生产代码 | D9 | S | 未开始 | 两条换成正向断言 |

### 阶段 4：度量与门禁

目标：把"测够了没有"变成数字，让数字只向好。

| 编号 | 任务 | 维度 | 规模 | 状态 | 验收 |
|---|---|---|---|---|---|
| 4.1 | JaCoCo：全模块只出报告，不设门槛。行与分支覆盖的基线入档 | D10 | S | 未开始 | 一条命令出报告 |
| 4.2 | PIT：先跑 common 全量，再跑 store 的纯逻辑包。突变分基线入档。给 AI 新写的测试文件做定向突变验证 | D10 D12 | M | 未开始 | 基线入档；有定向验证的流程 |
| 4.3 | 弱断言棘轮：`test/quality` 里加一个测试，把 D0 的四个计数做成已知清单，只许减不许增，照架构守护棘轮的样式 | D10 D0 | S | 未开始 | 新增一个恒真断言会红 |
| 4.4 | 基准规范化：基准全部提交；结果落成 JSON；`CommitLogLockBenchmark`、`MappedFileInsertBenchmark` 与 map 家族四个加比对脚本，误差棒以内算持平；store `src/main` 里两个手写计时基准迁走或删掉 | D7 | M | 未开始 | 有自动比对；生产 jar 里没有基准类 |
| 4.5 | 架构棘轮：已知违规六项逐项处置，或写明保留的理由 | D9 | S | 未开始 | 清单只减不增 |

### 阶段 5：约定与文化

目标：让改进不被回潮。与前四个阶段穿插进行。

| 编号 | 任务 | 维度 | 规模 | 状态 | 验收 |
|---|---|---|---|---|---|
| 5.1 | 一页测试约定：判据规则、命名、等待、夹具、修复带测试、新测试默认要过的检查项 | D12 | S | 未开始 | 文档存在，根 README 有入口 |
| 5.2 | 评审清单六问：它红了说明什么；期望值从哪来；等待有没有超时；路径是否隔离；装配是否走夹具；有没有进默认触发 | D12 D8 | S | 未开始 | 清单入档 |
| 5.3 | AI 写测试的规则：补进仓库的技能。等待用 `Await`，目录用 `@TempDir`，装配用 `ConfigMock`，契约测试放哪；AI 新增的测试跑一次定向突变 | D12 | S | 未开始 | 技能里有 WolfMQ 的小节 |
| 5.4 | 月度体检：一条命令出十三个维度的指标表 | D10 | S | 未开始 | 脚本可跑 |

## 四、暂不做

| 不做的事 | 理由 |
|---|---|
| 全量改测试名，1,522 个 `testXxx` | 改动面大，对保护的贡献为零。只约束新测试 |
| 设覆盖率数字目标 | 覆盖率是反向指标。只出报告，不设门槛 |
| 引入 AssertJ | 原生断言够用。引入会让近五千处断言出现两种风格 |
| 引入 Testcontainers | 目前没有多节点拓扑的测试需求，集群拉起器用脚本就够。等有容器化部署的测试需求再说 |
| 块设备级的掉电模拟 | 3.4 的强杀是进程崩溃，页缓存还在，不等于掉电。需要带故障注入的块设备，等存储层的恢复稳定之后再评估 |
| 确定性模拟、线性一致性检查 | 主从复制还在原型阶段。等它进入正式开发再评估 |
| e2e 从 TestNG 迁到 JUnit 5 | suite 与分组够用，两套框架的成本低于迁移成本 |

## 五、风险与前置

1. **wolf 构件不可远程解析。** `cn.coderule` 下三个 0.1.1 构件在 Maven Central 上是 404，已核。这是 1.2 与 1.3 的硬前置。
2. **e2e 的 SNAPSHOT 依赖同样不可远程解析。** 0.6 不做完，e2e 进不了 CI。
3. **契约测试会暴露实现间的差异。** 动手前先约定差异算缺陷还是允许的分叉，否则会卡在定性上。`CommitLogLock` 的重入是第一个要定性的。未接线的四个实现只有 74 到 100 行，多半是占位。
4. **生产代码的改动与进行中的重构重叠。** 2.4 到 2.6 与 3.9 碰的是分发、刷盘、偏移这几块，正是近期改得最多的地方。排在那块代码稳定之后，或并进重构一起做。
5. **与单元测试文章系列并行。** 系列只写不改，引用已提交的代码。改进会改变 HEAD，系列引用时带提交号即可。
6. **本机的真实数据目录。** `~/mq` 是在用的 store 目录，默认配置起 store 会注册到本机的 9876。集群拉起器与稳定性测试必须用独立目录与随机端口。
7. **工作区的 `target/classes`。** IDEA 起的 broker 跑在上面，`mvn` 编译会重写它。稳定性测试用独立进程时，类路径要指向快照目录。
8. **强杀类测试在两个系统上行为不同。** mmap 的页缓存与文件锁在 macOS 与 Linux 上不一样，CI 的 Linux 正好补上另一半。
9. **测试时间预算。** 默认构建守住一分钟以内。新增的浸泡与稳定性测试都不进默认触发。
10. **工具组合没验证过。** 0.5 没过之前不要上 4.1 与 4.2。argLine 合并是它的前置，所以 0.4 排在前面。

## 六、依赖关系

| 前置 | 之后才能做 |
|---|---|
| 0.1 提交测试资产 | 1.1 |
| 0.2 一键入口 | 1.1、1.4 |
| 0.4 argLine 合并 | 0.5，以及之后的 4.1、4.2 |
| 0.6 e2e 依赖可解析 | 1.3 的 e2e 任务、1.5 |
| 1.2 wolf 构件可解析 | 1.3 |
| 1.4 集群拉起器 | 1.5、3.4 |
| 2.3 等待替换 | 2.4 |
| 2.4 循环拆单步 | 3.4 |
| 2.7 夹具收拢 | 3.1 |
| 3.1 已接线的契约测试 | 3.2 |
| 3.3 不变量检查器 | 3.4 |
| 3.4 强杀后重启 | 3.5 |
| 2.1、2.2 弱断言处置 | 4.3 |

没有前置、随时可以做的：0.3、0.5、1.6、2.1 到 2.3、2.5 到 2.8、3.3、3.6 到 3.9、阶段 5 的全部。

## 七、先做这三件

1. **0.1 提交测试资产。** 今天就能做。
2. **0.2 一键入口。** 之后所有验收都靠它量。
3. **0.3 密闭性清理。** 改动小，消掉的是偶发失败。

## 八、与书的关系

计划落地的部分就是书里各章的实践半边：

| 阶段 | 喂给书的章 |
|---|---|
| 阶段 0、1 | 4 层次、12 环境与规模 |
| 阶段 2 | 2 判据是失败、6 接缝与替身、8 时间与并发 |
| 阶段 3 | 5 设计技术、7 契约、9 故障与恢复 |
| 阶段 4 | 10 性能、11 守护 |
| 阶段 5 | 13 过程、14 AI 时代、15 路线图 |

章号见[书的形态与目录候选](brainstorm/book-outline-candidates.md)。第 7 章契约与第 9 章故障与恢复目前只有缺口没有实践，3.1 与 3.4 做完才有东西可写。

## 附录：验收用的命令

在仓库根目录执行。第一行定义的 `T` 在五个业务模块的测试源码里搜。更多采集命令见实践全景的附录。

```sh
T() { grep "$@" common/src/test rpc/src/test registry/src/test store/src/test broker/src/test --include='*.java'; }

# D0 恒真断言族
T -rhE 'void constructor_[A-Za-z]+\(' | wc -l          # 68
T -rhoE 'assertNotNull\([a-zA-Z]+\);' | wc -l         # 520
T -rhoE 'assertDoesNotThrow' | wc -l                  # 247
T -rhoE 'void [a-zA-Z_]*(NotThrow|noThrow|NoException)[a-zA-Z_]*\(' | wc -l   # 113

# D5 固定等待
T -rhoE 'Thread\.sleep' | wc -l                      # 31

# D11 密闭性
T -rnE '"/tmp/' | wc -l                              # 4
find store -maxdepth 1 -name "*.class" | wc -l       # 2
grep -rn "SNAPSHOT" test/*/pom.xml | wc -l           # 1

# D2 参数化
T -rhoE '@ParameterizedTest' | wc -l                 # 0

# 空跑守卫：选跑之后核对报告里的用例数，0 就是没匹配到
grep -h "^Tests run" test/integration/target/surefire-reports/*.txt | awk -F'[:,]' '{s+=$2} END{print s+0}'
```

注释里的数字是 2026-12-21 的基线。
