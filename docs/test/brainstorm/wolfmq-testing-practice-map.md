# WolfMQ 测试实践全景

> 测试实践 · 工作笔记 · 2026-12-21 · [目录](README.md) · 对照：[理论坐标](testing-theory-dimensions.md) · 案例：[案例库](cases-and-defects.md)

目的：把 WolfMQ 现在的测试实践按十三个维度摊开，找到亮点和缺口。数据都能用附录的命令重跑。

口径：

* 基线是 HEAD `015763175`，用 `git archive` 导出到临时目录统计，不含工作区未提交的改动。工作区的数字单独标。
* `@Test` 是文本计数，业务模块里没有 `@TestInstance`，不会混入。`test/` 下的模块另算，原因见第二节。
* Mockito 文件按 `org.mockito` 搜，只搜 `import org.mockito` 会漏掉只用静态导入的文件。

## 结论

1. **分层机制已经成型，层数不是问题。** 七层里六层有实物。问题在触发与确定性：默认构建只跑单测和架构守护，仓库没有 CI，集成与端到端靠人记得去跑。
2. **最拿得出手的三块**：恢复测试的状态矩阵、JMH 实验档案、守护测试。第一块已提交，后两块大半未提交。
3. **债务最集中的是时间与并发。** 主代码没有时间接缝，测试靠固定 sleep。
4. **四个结构性缺口**：契约测试不能跨实现复用；没有度量工具；物理故障与稳定性测试为空；恒真与弱断言可以直接数出来。
5. **提交历史能当证据。** 修复与测试分属不同提交是常态，一次装配方式的改动会引出一串"把测试改到能编译"的提交。

## 一、规模

| 模块 | 主代码行 | 测试文件 | `@Test` | 测试行 | 测试 / 主代码 | Mockito 文件 | `@TempDir` 文件 |
|---|---|---|---|---|---|---|---|
| common | 17,520 | 69 | 541 | 4,562 | 0.26 | 13 | 1 |
| rpc | 10,079 | 112 | 472 | 4,332 | 0.43 | 38 | 0 |
| registry | 2,917 | 11 | 56 | 585 | 0.20 | 5 | 0 |
| store | 12,666 | 143 | 786 | 12,548 | 0.99 | 85 | 50 |
| broker | 13,482 | 163 | 818 | 12,185 | 0.90 | 113 | 3 |
| 合计 | 56,664 | 498 | 2,673 | 34,212 | 0.60 | 254 | 54 |

工作区的差别有两处：store 的 `@Test` 793 个，`@TempDir` 文件 51 个，多出来的都已暂存未提交；`assert*` 4,878 处，`verify(` 449 处。其余数字两个基线相同，包括第四节的恒真断言族、等待方式与命名三代。

读法：

* 测试代码量跟模块性质有关。common、rpc、registry 是契约和纯逻辑，比例在 0.2 到 0.43。store 和 broker 是有状态的行为，接近一比一。
* 碰真实文件的测试几乎都在 store。rpc 一个都没有。
* 约一半测试文件用到 Mockito，broker 最高，common 最低。

## 二、分层与触发

| 层 | 位置 | 规模 | 默认构建 | 触发方式 | 基线状态 |
|---|---|---|---|---|---|
| 业务模块单测 | 五个模块的 `src/test` | 498 个文件，2,673 个 `@Test` | 跑 | `mvn test` | 已提交 |
| 模块内集成 | store 的 `it/` 六个包 13 个文件；broker 的四个 `*FlowIntegrationTest` | store 110 个，broker 104 个 | 跑 | 同上 | 已提交 |
| 架构守护 | `test/architecture` | 3 个规则类，11 个 `@Test` 加 6 个参数化方法，展开 33 次 | 跑 | include `**/*DependencyTest.java` | 未提交 |
| 进程内集成 | `test/integration` | 18 个类，41 个方法 | 不跑 | `-Dtest='*WiringTest,*RoundTripTest,*BootstrapRegisterTest'` | 未提交 |
| 端到端 | `test/e2e`（TestNG） | 11 个类，16 个用例 | 不跑 | `-Dtest='*Test'`，需要本机集群 | 已提交 |
| 性能基准 | `test/performance`（JMH） | 12 个基准，11 份结果归档 | 不跑 | 各基准自带 `main` | 4 个已提交 |
| 空壳 | `test/api`、`test/quality`、`test/stability` | 0 | — | — | 只有 pom |

要点：

* **不用注解标记，用 surefire 的 include。** 默认不跑的模块把 include 写成 `**/NoTests.java`，这个模式永远匹配不到。显式运行靠 `-Dtest`，它的优先级高于 include。原因写在各模块 pom 的注释里。
* **`test/` 下的 `@Test` 不能直接数。** integration 的文本计数是 59，里面有 18 个 `@TestInstance`，真实方法数是 41。
* **两套框架。** 业务模块、architecture、integration 用 JUnit 5，e2e 用 TestNG，因为要用 suite 文件和分组。
* **运行说明只在 pom 注释和两个 README 里。** 根 README 没有测试章节。
* **端到端的 suite 文件漏了两个类。** `ClusterTest` 和 `PubTest` 不在 `suite-admin.xml` 与 `suite-client.xml` 里，只有显式 `-Dtest` 才会跑。
* **端到端依赖外部集群。** 代理地址 `127.0.0.1:8081`，注册中心 `127.0.0.1:9876`，要手工先起好。

## 三、维度对照矩阵

状态：✓ 做到　◐ 做到一半　✗ 缺口或债务

| 维度 | 已有的实践 | 判定 | 代表案例 |
|---|---|---|---|
| D0 判据 | 状态验证为主：`assert*` 4,840 处，`verify(` 446 处。编解码与快照往返 9 个文件。e2e 用收发集合相等判消息守恒 | ◐ 恒真与弱断言多 | 恒真断言族，`PubSubTest` |
| D1 层次 | 七层有六层有实物。分层靠类名后缀加 include | ◐ 机制成型，集成层默认不跑 | `NoTests` 占位，三条回环 |
| D2 设计技术 | 边界与状态矩阵手工展开。恢复测试 19 个场景，文件队列 36 个用例 | ◐ 业务模块 `@ParameterizedTest` 为 0 | `ConsumeQueueRecoveryIntegrationTest` |
| D3 替身与接缝 | 构造注入是默认写法。契约在 common。`MemoryCheckpointStore`、`ErrorConsumeQueue` 可以当 fake | ✓ 接缝够用，缺时间接缝 | 难测的五种结构 |
| D4 环境真实度 | store 50 个文件用 `@TempDir` 加真实 mmap 文件。进程内集成用随机端口 | ◐ 没有容器，没有物理掉电 | 测试装配漂移 |
| D5 时间与并发 | `Thread.sleep` 31 处分布在 13 个文件。带超时的 `future.get` 4 处。`CountDownLatch` 2 个文件 | ✗ 债务最集中 | 轮询助手三用十一不用 |
| D6 故障 | 文件级注入：截断、写坏单元、空文件、异常退出标志。`assertThrows` 30 个文件。两个 `knownGap_*` 用例 | ◐ 逻辑故障有，物理故障没有 | 恢复测试，`knownGap` |
| D7 质量属性 | JMH 基准 12 个加 11 份归档。两个手写计时基准。e2e 里的压测骨架 | ◐ 性能有实验没门槛，稳定、安全、兼容为空 | 基准实验档案 |
| D8 过程 | 提交类型里 `test` 577 个。修复与测试分属不同提交 | ◐ 没有 CI | 装配适配提交 |
| D9 静态与人工 | ArchUnit 双向棘轮。装配快照对比。编译期契约 | ✓ 有形，未提交 | `DependencyRule` |
| D10 度量 | 无 | ✗ | 可以直接数的弱断言 |
| D11 规模与隔离 | store 全量约 15 秒（12-18 实测）。随机端口。`forkedProcessTimeoutInSeconds` 600 | ◐ | `/tmp/test` 写死，空跑也成功 |
| D12 组织与 AI | 没有 CI，没有 hooks。仓库的 tdd 技能写了判据规则 | ◐ | `.agents/skills/tdd` |

判定合计：✓ 两个，◐ 八个，✗ 三个。

## 四、各维度的细节

### 4.1 恒真断言族（D0、D10）

HEAD 计数，全部是文本匹配：

| 形态 | 数量 | 说明 |
|---|---|---|
| `constructor_ShouldXxx` | 68 个方法，分布在 55 个文件 | 多数断言 new 出来的对象不是 null |
| `assertNotNull(单个变量);` | 520 处，240 个文件 | 混着恒真断言和有意义的判空 |
| `assertDoesNotThrow` | 247 处，124 个文件 | 其中 14 个文件的全部断言都是它 |
| 名字带 `NotThrow` 的测试方法 | 113 个，分布在 72 个文件 | `testShutdownDoesNotThrow` 一类 |

极端的例子：`TransactionServiceTest` 全文一个用例，断言 `assertNotNull(service)`。`TimerRecoverTest` 全文一个用例，断言恢复不抛异常，对恢复结果没有断言。

命名的三代并存：`testXxx` 1,522 个，占 57%；`xxx_ShouldYyy` 294 个；行为句式约 850 个。store 只有 7% 是行为句式，失败报告里的测试名经常说不出坏了什么。

### 4.2 设计技术（D2）

* **状态矩阵的范本。** `ConsumeQueueRecoveryIntegrationTest` 用 `seed`、`saveProgress`、`restart` 三个助手搭出"运行、存档、重启"三段式，用 `blankUnit`、`corruptUnit`、`createEmptyFile` 做故障注入，19 个用例覆盖干净关机、异常退出、存档领先或落后、半截写、空文件。
* **决策表的范本。** `CommitLogRecoveryTest` 7 个用例全用 mock，测的是"信任存档还是回退扫描"这条决策的四个分支。
* **边界值靠手工展开。** `DefaultMappedFileQueueTest` 36 个用例，`OffsetCodecTest` 15 个，覆盖负一、零、最大值、满文件。业务模块没有一个 `@ParameterizedTest`，唯一用到参数化的是 `test/architecture`。
* **组合好的例子。** `ConsumerFlowIntegrationTest` 是全仓唯一用 `@Nested` 的文件，9 个嵌套类 45 个用例。

### 4.3 接缝（D3）

做得好的：构造注入是默认写法；契约在 common，`MappedFileQueue`、`CheckpointStore`、`CommitLogFacade` 能直接 mock；`FileCommitLog` 的构造注释写明刷盘策略可替换，服务于测试与基准。

难测的五种结构：

| 结构 | 例子 | 测试里的后果 |
|---|---|---|
| 阻塞重试 | `FileConsumeQueue.enqueue` 失败后 `ThreadUtil.sleep(1000)` | 失败一次真等 1 秒 |
| 后台线程循环 | 32 个 `ServiceThread` 子类 | 只能起线程再等 |
| 直接取时间 | 主代码没有 `java.time.Clock`；store 与 broker 有 51 个文件直接取时间 | 过期与超时只能真等 |
| 构造里 new 依赖 | `FileConsumeQueue` 里 new 文件队列 | 文件队列换不成假的 |
| 事后注入 | `EnqueueService.inject(CommitLogSynchronizer)` | 在架构测试的已知违规清单里 |

主代码里的 sleep：broker 11 处，store 8 处，rpc 4 处，common 1 处。它们都没有接缝，`ThreadUtil.sleep` 是 wolf 的静态方法，只有 Mockito 的 `mockStatic` 能替换，全仓只在一个文件里用过。

测试夹具：按"五个业务模块的 `src/test` 里引用它的文件数"数，`ConfigMock` 55 个（工作区 56），`MessageMock` 20 个，`QueueMock` 1 个。12-18 的备料写的是 60、24、2，口径不同，引用前要统一。`BlockMock`、`SlotMock`、`ConsumeQueueMock` 零引用。

### 4.4 时间与并发（D5）

* 固定等待：`Thread.sleep` 31 处，其中 store 21 处，集中在分发家族。
* 同一个文件里的正反对照：`CommitListenerIntegrationTest` 第 328 行有轮询助手 `awaitUntil`，全文件只用了 3 次，另有 11 处 `Thread.sleep`。
* 有界等待的范本：`GroupFlusherTest` 起真实刷盘线程，用 `request.future().get(5, TimeUnit.SECONDS)` 等结果，用 `doAnswer` 控制水位第 3 次才推进。
* 并发测试的真线程很少：`new Thread` 5 处，`CountDownLatch` 2 个文件，`CyclicBarrier` 没有。`ReferenceResourceTest` 用两个 latch 起一组线程，测引用计数的竞态。
* 没有 jcstress，没有性质测试框架，没有 Awaitility。自写的 `Await` 在 `test/integration`，业务模块因为依赖方向用不到。

### 4.5 故障与恢复（D6）

* 文件级注入只有一处成体系，就是 4.2 说的恢复测试。
* 降级实现有测试：`ErrorConsumeQueue` 12 个用例，集成侧有一条"不存在的 topic 走降级队列"。
* 模拟异常：`assertThrows` 30 个文件，`thenThrow` 7 个文件。`ConsumeQueueRecoveryTest` 里有一条"一个队列恢复失败，别的照常"。
* 已知缺口写成测试：`knownGap_ConsumeOrderStore_ShouldNotBeRegistered`、`knownGap_AfterShutdown_TheRemotingPortKeepsListening`，注释写明修好后换成正向断言。已经有转正的先例：`rootDirFromYml_ShouldGetItsStoreDirectoriesCreated`。
* 没有的：进程级强杀，磁盘满，慢盘，网络分区，物理掉电。`test/stability` 是空目录。

### 4.6 性能（D7）

* JMH 基准 12 个：并发原语 7 个，IO 5 个。每个自带 `main`，无参跑全矩阵出汇总表，有参透传 JMH 命令行。
* 归档方式是人工的：每个基准旁边一份同名 `.md`，写环境、数据表、误差棒、结论、复现命令。没有 CI 基线比对，没有统计判定，结果不落盘。
* store 的 `src/main` 里另有两个手写计时的基准：`InsertBenchmark`、`CommitLogManagerBenchmark`。它们随生产 jar 发布。
* e2e 的 `src/main` 里有一套压测骨架 `ProduceBenchmarkSuit`，汇总 tps、qps、最大与平均耗时。

### 4.7 守护（D9）

* **棘轮。** `DependencyRule` 断言实际违规集合等于已知清单，新增报错，消失也报错。已知清单六项：store 的 domain 到 server 四对，meta 到 consumequeue 两对。
* **规则不用 ArchUnit 的断言接口。** ArchUnit 只当字节码导入器，规则是手写谓词加归一化后的字符串集合比较，嵌套类折到顶层，与行号无关。
* **棘轮自测。** `ruleEngine_ShouldReportNewAndFixedViolations` 用假数据验证棘轮引擎本身。
* **装配快照。** `DomainHarness.initializeTarget()` 先拍快照，只初始化目标组件，返回前置快照。`ContextSnapshots` 做深拷贝并按身份比较，因为 `getBeanMap` 返回的是实时引用，直接比永远相等。
* **期望清单来自设计文档。** `test/integration` 的 README 写明清单出自 `docs/project/design/` 的依赖分析报告，不是从运行结果反推。

## 五、测试基建

| 位置 | 内容 | 状态 |
|---|---|---|
| `common/src/main/.../testing/` | `ConfigMock`、`MessageMock` 等六个 Mock，随生产构件发布 | 已提交 |
| store 的 `it/` | 四个 `Base*IntegrationTest`，`@TempDir` 加手工装配，子类只声明场景 | 已提交 |
| `test/integration/src/main` | `Await`（15 秒超时，50 毫秒步进）、`TestConfigs`（随机端口）、`StoreProcess`、`BrokerProcess`、`DomainHarness`、`ContextSnapshots` | 未提交 |
| `test/e2e/src/main` | `ConfigManager`、`ClientManager`、`TopicManager` 等九个 manager，加压测骨架 | 已提交 |
| `test/performance` | 12 个基准加 11 份归档 | 4 个已提交 |

支撑类放 `src/main` 是有意的：不依赖 JUnit，可以跨模块复用，模块的 install 与 deploy 都跳过。同一个仓库里有两种纪律，store 的两个手写基准没有这层防护。

## 六、构建与触发

* **没有 CI。** 仓库里没有 `.github`，没有其他流水线配置，没有 git hooks。
* **没有度量与静态检查。** jacoco、pitest、failsafe、testcontainers 都没有。checkstyle、spotbugs、pmd 也没有。
* **JDK 25 的构建配置。** 根 pom 的 surefire 挂了 Mockito 的 javaagent 和 `--add-opens java.base/sun.nio.ch`，编译器开了 `<proc>full</proc>`。
* **三处配置隐患。** `common/pom.xml` 里 junit-jupiter 没写 scope，测试库进了编译期依赖。`store/pom.xml` 覆盖了 argLine，只挂 javaagent，没有根 pom 的 `--add-opens`，还带着一个没人赋值的 `@{argLine}`，影响未核实。`test/performance` 的 pom 不声明 jmh-core，靠 `wolf-common` 传递进来。
* **一个不可复现的依赖。** `test/e2e` 依赖 `rocketmq-remoting:5.2.1-SNAPSHOT`。
* **两个孤儿文件。** `store/DetailedFlushPerformanceTest.class` 与 `store/FlushPerformanceTest.class` 没有对应源码。

## 七、提交历史

全部历史 4,089 个提交。非合并提交按类型：feature 1,995，refactor 645，test 577，docs 287，feat 167，bugfix 114，rename 109，fix 63。

2026-11-01 以来的 605 个非合并提交：

| 事实 | 数量 |
|---|---|
| 改了 `src/test` 的提交 | 162 |
| `fix` 提交 | 57 |
| `fix` 里同时改了测试的 | 7 |

读法：

* **修复与测试分属不同提交是常态。** 所以"57 个里只有 7 个"不能读成"九成修复没有回归测试"，配套的测试可能在相邻的 `test` 提交里。要回答"多少修复有回归测试"，得逐个核对。
* **一次装配方式的改动引出一串适配提交。** 12-17 的 `db3083f0b` 改了 checkpoint 与 queue progress，12-18 的 `8952c47a6` 改了恢复方式，这两个提交都没动测试。随后 12-18 一天有 20 个 `test(store)` 与 `test(common)` 提交，其中 12 个是把测试改到适应新的装配方式：`construct … without …` 5 个，`wire … into …` 7 个。另外 8 个是新增覆盖或补断言。
* **测试跟着装配走，说明测试知道得太多。** 基类和夹具没有把"怎么造一个被测对象"收拢，装配一变，每个测试都要改。

## 八、RocketMQ 对照

上游是本机的 rocketmq-comment，基线 `29802331a`。上游的测试规模数字出自书稿 4.3 节。

| 方面 | RocketMQ | WolfMQ |
|---|---|---|
| 测试框架 | JUnit 4 为主 | JUnit 5 为主，e2e 用 TestNG |
| 规模 | 10.7 万行测试，对 19.3 万行主代码 | 3.4 万行，对 5.7 万行 |
| 进程内集成 | `BaseConf` 在一个 JVM 里起一个 namesrv 三个 broker，51 个子类 | store 的 `it/` 13 个文件，`test/integration` 的 harness |
| 端到端 | test 模块 146 个文件，其中 83 个 `*IT`，failsafe 在 `it-test` profile 里跑 | TestNG，需要外部集群 |
| 触发机制 | Maven profile | 类名后缀加 include 占位 |
| 等待工具 | `StoreTestUtil.waitCommitLogReput`，pom 声明了 awaitility | `Thread.sleep`，自写的 `Await` 与 `awaitUntil` |
| 度量 | JaCoCo，CI 上传 Codecov | 无 |
| CI | `.github/workflows` 下 9 条 | 无 |
| 结构测试 | 无 | ArchUnit 棘轮，未提交 |

## 九、判定汇总

亮点，按可写性排序：

1. 恢复测试的状态矩阵，已提交，自成体系。
2. 棘轮的实现与自测，未提交。
3. 装配快照对比，期望清单来自设计文档，未提交。
4. 分层靠构建配置，机制清晰。
5. JMH 实验档案的方法纪律。

债务，按风险排序：

1. 集成层默认不跑，又没有 CI。
2. 等待靠固定 sleep，主代码没有时间接缝。
3. 恒真与弱断言，数量见 4.1。
4. 契约测试不能跨实现复用：`CheckpointStore` 四个实现只有 File 有直接测试，`ConsumeQueue` 四个只有 File 和 Error，`CommitLogLock` 两个只有 Spin。
5. 物理故障与稳定性测试为空。
6. 没有度量工具。
7. 密闭性的漏洞：`/tmp/test` 写死三处，`BrokerBootstrapSmokeTest` 用默认配置，SNAPSHOT 依赖，孤儿 class。
8. 命名三代并存。

## 附录：采集命令

在仓库根目录执行。HEAD 快照用 `git archive` 导出到临时目录，不要用 `git stash`。

```sh
# HEAD 快照
SNAP=$(mktemp -d) && git archive HEAD common rpc registry store broker test | tar -x -C "$SNAP"

# 模块维度
m=store; R=$SNAP
find $R/$m/src/main/java -name "*.java" -exec cat {} + | awk 'NF' | wc -l
find $R/$m/src/test -name "*.java" | wc -l
grep -r "@Test" $R/$m/src/test --include="*.java" | wc -l
find $R/$m/src/test -name "*.java" -exec cat {} + | awk 'NF' | wc -l
grep -rl "org\.mockito" $R/$m/src/test --include="*.java" | wc -l
grep -rl "@TempDir" $R/$m/src/test --include="*.java" | wc -l

# 恒真断言族
grep -rhoE "assertNotNull\([a-zA-Z]+\);" $R/{common,rpc,registry,store,broker}/src/test --include="*.java" | wc -l
grep -rhoE "assertDoesNotThrow" $R/{common,rpc,registry,store,broker}/src/test --include="*.java" | wc -l
grep -rhE "void constructor_[A-Za-z]+\(" $R/{common,rpc,registry,store,broker}/src/test --include="*.java" | wc -l

# 等待方式
grep -rhoE "Thread\.sleep" $R/{common,rpc,registry,store,broker}/src/test --include="*.java" | wc -l

# test/ 下要去掉 @TestInstance
grep -rhoE "@Test[A-Za-z]*" $R/test/integration/src/test --include="*.java" | sort | uniq -c

# 提交历史
git log --no-merges --since=2026-11-01 --format=%H | while read c; do
  git show --format= --name-only $c | grep -q "src/test/" && echo T || echo -
done | sort | uniq -c
```
