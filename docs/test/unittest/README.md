# 单元测试：理论与 WolfMQ 实践

> 测试的数量不是保护。能一句话说出"它失败时说明什么"的测试，才是。<br />
> 这个系列用单元测试的经典判据，对照 WolfMQ 自己的两千多个测试用例。

本系列逐篇讲一个单元测试的理论判据：先说理论怎么说，再看 WolfMQ（对外名 Clean-RocketMQ）的测试代码里是怎么做的，最后落到 RocketMQ 的对照。
写作顺序与每篇要点见下方的文章地图。

## 系列思路

### 两条线：理论判据 → WolfMQ 实践

* 理论：定义与两派、测试替身、好测试的判据、分层、可测性、并发与异步、约定的守护。每篇只取一个判据。
* 实践：五个业务模块的 2,673 个 `@Test`，加上带路径的正反案例。素材源是框架设计系列的工作笔记[《专题分析：单元测试的理论与 WolfMQ 实践》](../../article/framework/brainstorm/unit-testing-analysis.md)，动笔前按当时的 HEAD 复核数字。

### 三幕

* 第一幕 判据：什么是好的单元测试。定义、验证方式、替身、不可能失败的测试。
* 第二幕 设计：可测性。接缝、接口的契约测试、等待与异步。
* 第三幕 工程化：让测试跑得住。分层与构建配置，加上三篇可选：基建、守护、度量。

### 边界

* 与框架设计系列第 11 篇[《测试支撑》](../../article/framework/test-support.md)的分工：那篇讲框架把可测性设计进接缝，本系列讲测试本身。
* 只写不改：文章指出的测试缺陷只写进文章，不在本系列里改测试代码。
* 文章喂书：对应 `docs/book/rocketmq-test.md`。

## 写作约定

沿用框架设计系列的约定，两处调整标了「调整」。

* 读者：对 MQ、存储引擎设计感兴趣的外部读者。讲判据、取舍与代价，不讲测试工具的用法。
* 主语：WolfMQ。RocketMQ 用来对照取舍。
* 基线：以已提交代码为准（本文数字核对于 015763175，2026-12-21）。未提交标「进行中」；动笔前按当时的 HEAD 复核。
* 形式：一文件一篇，英文 kebab-case 文件名、不带序号，顺序以本文目录为准，中文标题。
* 写法：一篇一个判据，理论在前、WolfMQ 实践在后；一篇一个观点，三个支撑，一处 RocketMQ 对照；能用数据就不用形容词。
* 引用：理论出处逐条核对原文后再写；代码事实（路径、方法名、行号、提交号）动笔前逐个打开核对。
* 配图：放 `img/`，每篇 1 到 3 张、按内容需要；沿用 `<img src="/docs/test/unittest/img/..." />` 的写法；fireworks 的 JSON 源与 SVG 同目录，改图从 JSON 改再重渲染。
* 单篇流程（调整）：先提纲——观点、三个支撑、RocketMQ 对照、配图清单——点头后成文。替代框架系列的「先攒素材再成文」。
* 名称：正文用 WolfMQ，代码标识符保持原样。

路径写法：WolfMQ 的 Java 路径省略 `src/main/java/com/wolfmq/` 前缀；测试代码省略 `src/test/java/com/wolfmq/<模块>/` 前缀，必要时在前面标出模块名。

对照源码：

* WolfMQ：本仓库。
* rocketmq-comment：[wolforest/rocketmq-comment](https://github.com/wolforest/rocketmq-comment)，本机 `~/code/github/rocketmq-comment`。

## 文章地图

状态：已落地 / 进行中 / 规划中。

### 第一幕 判据：什么是好的单元测试

- [ ] **1. 单元测试看依赖，不看大小** `unit-test-criteria.md` ｜ 规划中
  * 观点：是不是单元测试，取决于协作者怎么处理，不取决于被测类有多大。好测试只有三条硬判据：隔离、快、定位。
  * 独处与合群：同一个类带着真实协作者跑是合群测试，换掉协作者是独处测试，两者都是单元测试。WolfMQ 的四种写法铺满这条光谱：纯对象、真实资源、协作者替身、半集成。
  * 全景：五个业务模块 2,673 个 `@Test`、3.4 万行测试代码对 5.7 万行主代码，比例 0.60；254 个文件用到 Mockito，54 个文件用 `@TempDir`。
  * 三判据对照：隔离基本做到，快做到，定位只做到一部分，命名三代并存。后面三篇逐条展开。
  * RocketMQ 对照：上游的测试 / 主代码比例，与 JUnit 4 的手工临时目录。
  * 配图：三判据对照图；独处与合群的光谱。
  * 素材：common 的 `domain/offset/consumequeue/QueueOffsetTest`、store 的 `infra/file/DefaultMappedFileTest` 与 `DefaultMappedFileQueueTest`、store 的 `domain/messagequeue/queue/MessageServiceTest`、store 的 `it/` 包。

- [ ] **2. 验证状态，还是验证交互** `state-or-interaction.md` ｜ 规划中
  * 观点：经典派与模拟派的分野在「验证什么」。交互验证把测试钉在实现上，WolfMQ 以状态验证为主是对的。
  * 验证方式：`assert*` 4,840 处，`verify(` 446 处，交互验证不到一成。
  * 替身只当桩用：全仓手动 `mock()` 加构造注入，`@InjectMocks` 与 `MockitoExtension` 都是零。反面是 store 的 `api/CommitLogStoreImplTest`（整类只验转发）与 `domain/messagequeue/queue/CheckpointServiceTest`（十个桩换一次 `verify`）。
  * RocketMQ 对照：上游的 Mockito 文件分布与用法。
  * 配图：经典派与模拟派对照；各模块 `assert*` 对 `verify(` 的分布。
  * 素材：`MessageServiceTest`、store 的 `domain/commitlog/flush/GroupFlusherTest`。

- [ ] **3. 测试替身按用途分** `test-doubles.md` ｜ 规划中
  * 观点：dummy、stub、spy、mock、fake 的区别在用途。验证状态时，stub 或 fake 就够。
  * 替身在仓库里的样子：fake 是 `MemoryCheckpointStore`、`EmptyFlushManager`。
  * `common/testing/` 的六个「Mock」其实是对象工厂，其中三个零引用。
  * 替身必须遵守真实契约：`MessageServiceTest` 的假绿，`isValid()` 要求 `messageLength > 0`，提交 `c9789b4c0` 修复。
  * RocketMQ 对照：上游的 `TestUtils.createBaseDir` 与散落的夹具。
  * 配图：替身按用途分类与 WolfMQ 的对应物；`MessageServiceTest` 的契约失真示意。
  * 素材：`common/testing/`、`MessageServiceTest`、store 的 `domain/consumequeue/service/ConsumeQueueFlusherTest`。

- [ ] **4. 不可能失败的测试** `tests-that-cannot-fail.md` ｜ 规划中
  * 观点：用例数不等于保护。判据是一句话说得出「它失败时说明什么」。
  * 说不出失败含义的测试：68 个 `constructor_ShouldXxx`；store 的 `domain/dispatcher/DispatchManagerTest` 起线程、sleep、停，零断言；`infra/file/AllocateRequestTest` 在注释里承认简化。
  * 名字即失败报告：`testXxx` 占 57%，`xxx_ShouldYyy` 占 11%，行为句式占 32%。正例是 `QueueOffsetTest.snapshotRoundTripKeepsEmptyShards`。
  * 没有突变测试工具，自验证只能靠审。正面对照是 store 的回归测试，如 `domain/commitlog/file/CommitLogRecoveryTest`。
  * RocketMQ 对照：`testXxx` 习惯随代码移植，上游占 82%。
  * 配图：命名三代按模块的分布；「它失败时说明什么」判定流程。
  * 素材：`domain/consumequeue/it/ConsumeQueueRecoveryIntegrationTest`、`infra/file/DefaultMappedFileTest`。

### 第二幕 设计：可测性

- [ ] **5. 可测性是设计出来的** `testability-seams.md` ｜ 规划中
  * 观点：接缝决定可测性。WolfMQ 的构造注入是默认写法，缺口集中在时间与阻塞。
  * 五种好接缝：`FileCommitLog` 的构造注入、契约可以 mock、`MessageEncoder` 与 `OffsetCodec` 的纯函数、`QueueOffset` 的快照往返、`LatencyFaultToleranceImpl` 的 lambda 参数。
  * 五种难测结构：阻塞重试（`ThreadUtil.sleep(1000)`）、32 个 `ServiceThread` 子类、直接取时间、构造里 new 依赖、事后注入。
  * 反射窥探内部的取舍：store 的 `infra/memory/TransientPoolTest` 反射失败时静默返回 false；broker 的 `BrokerBootstrapSmokeTest` 用反射，但注释写明了理由。
  * RocketMQ 对照：上游怎么处理同类接缝。
  * 配图：接缝地图；五种难测结构及其测试代价。
  * 素材：store 的 `domain/commitlog/file/FileCommitLog`、`domain/consumequeue/file/FileConsumeQueue`、`common/domain/offset/consumequeue/QueueOffset`。

- [ ] **6. 接口的测试收益有两半** `contract-tests.md` ｜ 规划中
  * 观点：接口给测试的收益有两种，让协作者可替换，让多个实现共用一份契约测试。WolfMQ 兑现了前一半。
  * 可替换：约一半测试文件用 Mockito 替换契约。
  * 契约测试的缺口：`CheckpointStore` 四个实现只有 File 有直接测试，`ConsumeQueue` 只有 File 与 Error，`CommitLogLock` 只有 Spin。
  * 写法现成：`test/architecture` 的 `@ParameterizedTest` 加 `@MethodSource`，全仓仅有的两处参数化（进行中，未提交）。
  * RocketMQ 对照：上游 `MessageStore` 的插件机制怎么测。
  * 配图：接口的两半；三个契约的测试缺口。
  * 素材：common 的 `domain/offset/checkpoint/store/`、`foundation/lock/commitlog/`。

- [ ] **7. 单测慢不慢，看等待，不看 IO** `waiting-not-io.md` ｜ 规划中
  * 观点：把单测变慢、变抖的不是真实文件，是等待。
  * 真实文件不慢：store 有 50 个文件用 `@TempDir` 跑真实的 mmap 文件，全量十几秒。
  * 固定等待的代价：测试代码里 store 有 21 处 `Thread.sleep`；store 的 `server/ha/core/WakeupCoordinatorTest` 分不清「唤醒成功」与「自然超时」。
  * 手段阶梯：拆出可直接调用的步骤、注入执行器与时钟、带超时的条件等待、固定 sleep。正例是 `Await`、`GroupFlusherTest` 的有界等待、`infra/file/ReferenceResourceTest` 的栅栏。
  * RocketMQ 对照：上游 store 的测试把等待收进了 `StoreTestUtil.waitCommitLogReput`。
  * 配图：手段阶梯；固定等待与条件等待的时间线。
  * 素材：test/integration 的 `Await`（进行中，未提交）、`GroupFlusherTest`、`ReferenceResourceTest`。

### 第三幕 工程化：让测试跑得住

- [ ] **8. 分层靠构建配置** `test-layering.md` ｜ 规划中
  * 观点：金字塔的每一层回答一个问题。WolfMQ 用 surefire 的 `<include>` 分层，机制清晰，缺的是触发约定。
  * 五层与默认是否执行：模块单测、store 的 `it/`、`test/architecture` 随默认构建跑；`test/integration` 与 `test/e2e` 不跑。
  * 机制：`**/NoTests.java` 占位永远匹配不到，等于排除整个模块；`-Dtest` 的优先级高于 `<include>`。
  * 缺口：进程内集成默认不跑，又没有 CI，靠人记得去跑。
  * RocketMQ 对照：上游的单测与集成怎么组织。
  * 配图：WolfMQ 的测试分层与默认是否执行；运行入口。
  * 素材：根 `pom.xml`、各 `test/*/pom.xml` 的注释。

以下三篇可选，按写作进度取舍。

- [ ] **9. 测试基建放在哪** `test-infrastructure.md` ｜ 规划中
  * 观点：基建的位置决定谁能用。
  * `common/testing/` 放在生产构件里：`ConfigMock` 被 60 个文件引用，`MessageMock` 24 个。
  * store 的四个 `Base*IntegrationTest`；test/integration 的 `DomainHarness` 与 `ContextSnapshots`，用快照对比守装配。
  * 新旧并存：`DefaultMappedFileQueueTest` 里写死的 `/tmp/test` 与 `@TempDir`；`NextOffsetSetterTest` 的临时目录泄漏；基类里空壳的 `resetStoreContext()`。
  * RocketMQ 对照：`StoreTestUtil`。
  * 配图：基建的位置与依赖方向。
  * 素材：`common/testing/`、store 的 `it/` 基类、test/integration 的支撑类（进行中，未提交）。

- [ ] **10. 约定变成测试** `conventions-as-tests.md` ｜ 规划中，内容未提交
  * 观点：写进测试的约定才靠机器守。
  * 棘轮：`test/architecture` 三个规则类 11 个 `@Test`，断言违规集合必须恰好等于已知清单，新增和消失都报错。
  * 装配快照：13 个 `*BootstrapRegisterTest` 用注册表的差集守装配。
  * RocketMQ 对照：上游没有架构守护测试。
  * 配图：棘轮机制；装配快照的差集。
  * 素材：`test/architecture/`、`test/integration/`，两个模块都未提交。

- [ ] **11. 度量测试：覆盖率、突变与计数的坑** `measuring-tests.md` ｜ 规划中
  * 观点：覆盖率适合做反向指标，断言强度要靠突变测试；度量之前先统一口径。
  * 全仓没有 jacoco，也没有 pitest。
  * 计数的坑：Mockito 文件搜 `org.mockito` 得 254 个，只搜 `import org.mockito` 得 55 个；文本计数会混入同名方法；rpc 工作区有 145 个被忽略的 protobuf 生成文件。
  * 耗时的口径：surefire 报告里各用例耗时之和，不含编译与 fork 进程启动。
  * RocketMQ 对照：注释版的主代码行数含大量注释，比例只能看量级。
  * 配图：同一仓库几种数法的差异。
  * 素材：工作笔记的「数据口径」与附录的采集命令。

## 待办

框架设计系列第 9、10、11 篇与仓库现状有八处口径出入。本系列不改它们，只按现状写对；出入留在这里，等决定怎么改。

| 位置 | 现在的说法 | 实际 |
|---|---|---|
| 第 10 篇、地图第 10 条 | "守护规划中"，`test/architecture` 还没有测试源码 | HEAD 属实。工作区已有 11 个 `@Test`，随默认构建执行（进行中） |
| 第 11 篇表格 | `architecture` 空壳 | 同上 |
| 第 11 篇表格 | `quality` 有 | 没有 Java 源码 |
| 第 11 篇表格 | e2e 13 个测试类 | `src/test` 下 12 个文件 |
| 第 11 篇 | `common/testing/` 提供六个跨模块 Mock | 六个属实，三个零引用 |
| 第 11 篇 | 各业务模块内部还有大量 `Base*IntegrationTest` 基类 | 只有 store 的四个 |
| 第 11 篇 | Checkpoint 有 Memory 实现，测试不用落盘 | 属实，但 `MemoryCheckpointStore` 自己没有被测的测试 |
| 第 9 篇 | "接口先行的收益在测试" | 兑现的是可替换，契约测试复用没有做 |
