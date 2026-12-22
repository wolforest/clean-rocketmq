# 专题分析：单元测试的理论与 WolfMQ 实践

> 框架设计系列 · 工作笔记 · 2026-12-18 · [目录](../README.md) · 相关正篇：[测试支撑](../test-support.md)、[命名约定与分层约定](../naming-and-rules.md)、[存储的接缝](../storage-contracts.md)

目的：为"单元测试"主题的文章备料。先把理论上的判据摆出来，再用全仓数据对照 WolfMQ 的实践，最后落到可写的观点，以及系列里说过、但还没兑现的承诺。

数据口径：

* 两列基线并列。HEAD = `854d7c25e`，工作区含未提交改动。按系列约定，文章引用以 HEAD 为准，工作区的数字标「进行中」。
* 测试文件 = 模块 `src/test` 下的 `.java` 文件数，含支撑类。`@Test` = 文本匹配到的行数，五个业务模块逐个核对过，与方法级命名统计的总数一致。
* Mockito 文件 = 出现 `org.mockito` 的测试文件。只搜 `import org.mockito` 会漏掉只用 `import static org.mockito.Mockito.*` 的文件，数量会少一个量级。
* 行数 = 非空行。rpc 的主代码按 HEAD 计：工作区 `rpc/src/main/java` 下另有 145 个被 `.gitignore` 忽略的 protobuf 生成文件（`apache/rocketmq/v2/`，约 6.5 万行），不算主代码。
* 路径：主代码省略 `src/main/java/com/wolfmq/` 前缀；测试代码省略 `src/test/java/com/wolfmq/<模块>/` 前缀。

## 结论

1. **规模和速度都不是问题。** 五个业务模块在 HEAD 上有 2,674 个 `@Test`、3.4 万行测试代码，对 5.7 万行主代码，比例约 0.6；store 与 broker 接近 1 : 1。store 全量 803 条测试里有 52 个类用真实的 mmap 文件，实测合计 15.4 秒。
2. **验证以状态为主。** 工作区约 4,900 处 `assert*`，对 449 处 `verify(`，交互验证不到一成。
3. **问题集中在三处。** 一批不可能失败的测试（`constructor_ShouldXxx` 有 68 个）；并发代码靠固定 `Thread.sleep` 等待；命名三代并存，失败报告里的测试名经常说不出坏了什么。
4. **接口的测试收益只兑现了一半。** 接口让协作者可以被替换，这一点用得很充分；"一份契约测试跑遍所有实现"没有做。Checkpoint 四个实现只有 File 有直接测试，ConsumeQueue 四个只有 File 和 Error，CommitLogLock 两个只有 Spin。
5. **守护已经落地，但未提交。** `test/architecture` 的依赖方向棘轮和 `test/integration` 的装配契约测试都只在工作区。系列第 10、11 篇的口径动笔前要更新，见第四节。
6. **测试支撑有注水的部分。** `common/testing/` 的六个 Mock 里，`BlockMock`、`SlotMock`、`ConsumeQueueMock` 零引用。

## 一、理论：文章可用的判据

### 1.1 定义看依赖，不看大小

单元测试的三条工程判据：

* **隔离**：不依赖其他测试的执行顺序和遗留状态，不依赖进程外的服务。
* **快**：单个用例在毫秒到百毫秒量级，开发者愿意一直跑。
* **定位**：失败时能把范围缩到一个单元。

决定性的不是被测类有多大，而是协作者怎么处理。同一个类，带着真实协作者跑通叫合群测试（sociable），把协作者换掉叫独处测试（solitary）。两者都是单元测试，差别是风格。

### 1.2 两派：经典派与模拟派

| | 经典派（Detroit） | 模拟派（London） |
|---|---|---|
| 协作者 | 尽量用真的，只在进程边界替换 | 被测对象以外都用 mock |
| 验证什么 | 状态：返回值、可观察的状态 | 交互：调了谁、传了什么 |
| 设计上的作用 | 测试是回归网 | 测试先定角色，再定实现 |

模拟派的代价是交互验证把测试钉在实现细节上：重构不改行为，测试也会变红。

出处：Fowler《Mocks Aren't Stubs》（2007）；Freeman 与 Pryce《Growing Object-Oriented Software, Guided by Tests》（2009）。

### 1.3 测试替身按用途分

| 替身 | 用途 | WolfMQ 里的样子 |
|---|---|---|
| dummy | 只为填参数，不被使用 | `mock(ConsumeQueueFacade.class)`，没打桩（`MessageServiceTest`） |
| stub | 对调用返回预设值，或用回调模拟状态推进 | `when(commitLog.select(7L)).thenReturn(invalid)`；`doAnswer(...).when(fileQueue).flush(0)` |
| spy / mock | 记录交互，核对调了谁、调了几次、传了什么 | `verify(fileQueue, atLeast(3)).flush(0)`（`GroupFlusherTest`） |
| fake | 能用的简化实现 | `MemoryCheckpointStore`、`EmptyFlushManager` |

判据：验证状态，stub 或 fake 就够；只有验证交互才需要 spy 和 mock。

出处：Meszaros《xUnit Test Patterns》（2007）。

### 1.4 好测试的判据

* **FIRST**：Fast、Independent、Repeatable、Self-validating、Timely。
* **AAA**：准备、执行、断言三段分开写。
* **一个测试一个行为**：名字说的是行为，失败报告本身就说明哪里坏了。

反面判据：说不出"它失败时意味着什么"的测试是负资产。它占构建时间，还制造覆盖率的错觉。

### 1.5 分层：金字塔与蜂巢

* 金字塔（Cohn 2009；Fowler 2012）：底层单元测试多，顶层端到端少。理由是反馈速度和定位能力。
* 蜂巢（Spotify 工程博客，2020）：服务化之后把"集成"这一层做厚，单元层只留纯逻辑。
* "Write tests. Not too many. Mostly integration."（Guillermo Rauch，2018）。

比例不是判据。每一层回答一个问题：单元层回答逻辑对不对，集成层回答装配对不对，端到端回答用户能不能用。

### 1.6 可测性是设计出来的

* **接缝**：不改源码就能替换行为的点。可测性取决于接缝的数量和清晰度，和第 16 篇讲扩展性的公式是同一个。
* 常见接缝：构造注入、接口、函数参数、时间与随机源的注入。
* 争议：为了可测加的间接层会不会伤设计。界线在于接缝有没有真实用途。有第二个实现、有替换需求的是好设计；只为假想的通用性加的参数是税。
* 覆盖率适合做反向指标：覆盖低，说明测得不够。拿它当目标，数字就会失真。

### 1.7 并发与异步

不确定性有三个来源：线程调度、时间、外部事件。处理手段从好到差：

1. 把线程循环拆成可以直接调用的步骤，测试不碰线程。
2. 注入执行器和时钟。
3. 带超时的条件等待。
4. 固定 `sleep`：给短了偶发失败，给长了白白变慢。

### 1.8 约定要靠机制守

写在文档里的约定靠人守，写进测试的约定靠机器守。两种现成的形态：

* **架构守护**：读字节码，断言依赖方向。
* **棘轮**：已知违规列成清单。清单外出现违规报错，清单里的违规消失也报错。只许缩，不许涨。

## 二、WolfMQ 的实践

### 2.1 规模

| 模块 | 主代码文件 | 主代码行 | 测试文件 | `@Test` | 测试行 | 测试 / 主代码 | 每个 `@Test` 的行数 | Mockito 文件 | `@TempDir` 文件 |
|---|---|---|---|---|---|---|---|---|---|
| common | 384 | 17,879 | 66 | 535 | 4,464 | 0.25 | 8.3 | 11 | 1 |
| rpc | 178 | 10,079 | 112 | 472 | 4,332 | 0.43 | 9.2 | 38 | 0 |
| registry | 32 | 2,917 | 11 | 56 | 585 | 0.20 | 10.4 | 5 | 0 |
| store | 174 | 12,759 | 144 | 793 | 12,618 | 0.99 | 15.9 | 85 | 51 |
| broker | 163 | 13,480 | 163 | 818 | 12,185 | 0.90 | 14.9 | 113 | 3 |
| 合计 | 931 | 57,114 | 496 | 2,674 | 34,184 | 0.60 | 12.8 | 252 | 55 |

HEAD 数字。工作区的差别：common 多 4 个测试文件（`domain/offset/` 下的 offset 测试），store 多 10 个 `@Test`，都未提交。

读法：

* 测试代码量跟模块的位置有关。common、rpc、registry 是契约和纯逻辑，用例短而密，每个 8 到 10 行。store 和 broker 是有状态的行为，每个 14 到 16 行，测试代码接近主代码。
* 约一半测试文件用到 Mockito。broker 最高（113 / 163），common 最低（11 / 66）。
* 碰真实文件的测试几乎都在 store（51 个文件）；broker 只有 3 个，common 1 个。

支撑模块（工作区）：

| 模块                                         | 内容                             | 默认构建 | 状态             |
| ------------------------------------------ | ------------------------------ | ---- | -------------- |
| `test/architecture`                        | 3 个规则类、2 个支撑类，11 个 `@Test`     | 跑    | 进行中，HEAD 上没有源码 |
| `test/integration`                         | 18 个测试类、59 个 `@Test`，另有 8 个支撑类 | 不跑   | 进行中，HEAD 上没有源码 |
| `test/e2e`                                 | 12 个文件、26 个 `@Test`，另有 22 个支撑类 | 不跑   | 已提交            |
| `test/performance`                         | JMH 基准，没有 `@Test`              | 不跑   | 部分提交           |
| `test/api`、`test/quality`、`test/stability` | 没有 Java 源码                     | —    | 空壳             |

`test/integration` 的 18 个测试类分三种：13 个 `*BootstrapRegisterTest`、3 个 `*WiringTest`、2 个 `*RoundTripTest`。

### 2.2 工具栈

* JUnit 5（Jupiter）加原生 `Assertions`。全仓没有 AssertJ；`@DisplayName` 2 个文件，`@Nested` 1 个文件；`@ParameterizedTest` 只出现在 `test/architecture` 的两个类里。
* Mockito 5.24.0，以 `-javaagent` 挂在 surefire 上（根 `pom.xml`）。写法是内联 `mock(X.class)` 加 `when().thenReturn()`。全仓没有 `MockitoExtension` 和 `@InjectMocks`；`@Mock` 注解出现在 50 个文件里；`mockStatic` 只在 1 个文件里出现过（`GrpcConsumerListenerTest`）。
* surefire 带 `--add-opens java.base/sun.nio.ch=ALL-UNNAMED`，mmap 测试要访问 `sun.nio.ch`。
* TestNG 只在 `test/e2e`，ArchUnit 1.4.2 只在 `test/architecture`，JMH 1.37 只在 `test/performance`。
* 全仓没有 `@Tag`、`@Disabled`、`@Ignore`。
* 没有 jacoco，也没有 pitest。覆盖率和突变分数都没有度量。

### 2.3 分层靠构建配置

| 层 | 默认构建 | 机制 |
|---|---|---|
| 业务模块单测 | 跑 | 模块 pom 没有 surefire 排除 |
| 模块内集成测试（store 的六个 `it/` 包，13 个文件） | 跑 | 同上；四个 `Base*IntegrationTest` 基类，子类只声明场景 |
| 架构守护（`test/architecture`） | 跑 | `<include>**/*DependencyTest.java</include>` |
| 进程内集成（`test/integration`） | 不跑 | `<include>**/NoTests.java</include>` 占位，显式 `-Dtest=` |
| 端到端（`test/e2e`） | 不跑 | 同上；需要运行中的 broker（127.0.0.1:8081） |

要点：

* 不用注解标记，用 surefire 的 `<include>`。占位模式 `**/NoTests.java` 永远匹配不到，等于把整个模块排除。`-Dtest` 的优先级高于 `<include>`，所以显式运行不受影响。这些原因写在各模块 pom 的注释里。
* 运行说明只存在于 pom 注释里。根 README 没有测试章节，`docs/test/test.md` 只有一行标题。
* 进程内集成测试默认不跑，靠人记得去跑。什么时候跑、有没有接进持续集成，仓库里没有记录。

### 2.4 四种写法

| 写法 | 特征 | 代表 | 主要分布 |
|---|---|---|---|
| 纯对象 | 不用替身，断言状态，行为句式命名 | `QueueOffsetTest`、`MessageEncoderTest` | common |
| 真实资源 | `@TempDir` 加真实文件，手工装配，不用或很少用替身 | `DefaultMappedFileQueueTest`、`FileCommitLogTest`、`ConsumeQueueFlusherTest` | store 的 infra 与 file |
| 协作者替身 | 被测对象是真的，协作者用内联 mock | `MessageServiceTest`、`GroupFlusherTest` | broker、rpc，以及 store 的 service |
| 半集成 | 起线程或起进程，靠 `Base*` 基类或 `DomainHarness` | `BaseCommitLogIntegrationTest`、`*WiringTest` | store 的 `it/`、`test/integration` |

**纯对象。** `QueueOffsetTest`（工作区，未提交）是标准形态：三段各三四行，空行分开，不用注释。

```java
@Test
void snapshotRoundTripKeepsEmptyShards() {
    QueueOffset offset = new QueueOffset(3);
    offset.updateQueueOffset(42L);
    offset.updateCommitOffset(1, 100L);

    String snapshot = offset.getSnapshot();
    QueueOffset restored = new QueueOffset(3);
    restored.restoreFrom(snapshot);

    assertEquals(42L, restored.getQueueOffset());
    assertNull(restored.getCommitOffsets()[0]);
    assertNotNull(restored.getCommitOffsets()[1]);
    assertEquals(100L, restored.getCommitOffsets()[1].get());
```

**真实资源。** `ConsumeQueueFlusherTest` 里两个验证行为的用例都用真的 `DefaultQueueProgress`、`FileCheckpointStore`、`FileConsumeQueue`：写入、起线程、关闭，然后断言刷盘水位和快照。第二个用例是本周新增的，未提交。同一个类里另外三个查服务名、查注册的用例对 `QueueProgress` 用 mock。

`FileCommitLogTest` 是 helper 最全的一个：707 行，28 个用例，四个 helper（`createCommitLog`、`createMessage`、`insertUntilRoll`、`createMessageOfLength`），其中 `createCommitLog` 就是手工装配的构造注入。

`FileCheckpointStoreTest` 只有一个用例：写 8 个字段、save、换一个新实例 load、12 个断言，最后再验证二次 load 不留旧快照。往返测试写起来紧凑，但一个方法里查了十几件事，失败时不知道是哪一件。

**协作者替身。** `MessageServiceTest.getSkipsNullMessagesAndSetsStatus`：`new MessageService(mock, mock)`，用 `when` 打桩，断言返回的 `DequeueResult`。这是典型的经典派写法，替身是 stub，验证的是状态。

**半集成。** `GroupFlusherTest` 真起线程，用 `request.future().get(5, TimeUnit.SECONDS)` 做有界等待，`finally` 里 shutdown。`CommitListenerTest` 和 `DispatchManagerTest` 用的是固定 `sleep`。

### 2.5 测试基建

`common/testing/` 放在 `src/main`，随生产构件发布：

| 类 | 用途 | 被引用的文件数 |
|---|---|---|
| `ConfigMock` | 组装带全部子配置的 `StoreConfig`、`BrokerConfig` | 60 |
| `MessageMock` | 构造合法的 `MessageBO` | 24 |
| `QueueMock` | 构造队列 | 2 |
| `BlockMock`、`SlotMock` | 定时轮 | 0 |
| `ConsumeQueueMock` | ConsumeQueue | 0 |

`test/integration` 的支撑类也在 `src/main`：

* `Await`：50 毫秒一轮，15 秒超时，超时时报出等了多久。
* `TestConfigs`：写最小的 yml，取随机端口。
* `DomainHarness`（80 行）：按 `ComponentRegister` 的顺序逐个 `initialize()`。`initializeTarget()` 先给容器拍快照，只初始化目标这一个组件，再返回新的快照，两次一比就知道它注册了什么。

业务模块的单测用不到 `Await`：依赖方向不允许 store 依赖 `test/integration`。所以 store 的并发测试只能自己写 `Thread.sleep`。

### 2.6 生产代码的可测性

做得好的：

* 构造注入是默认写法。`FileCommitLog` 的构造注释直接写明刷盘策略可替换，服务于测试与基准（`store/domain/commitlog/file/FileCommitLog.java:62`）。
* 契约在 common，`MappedFileQueue`、`CheckpointStore`、`CommitLogFacade` 都能直接 mock。
* 纯函数：`MessageEncoder` 的 `encode`、`validate`、`calculateMessageLength`，`OffsetCodec` 的 `encode`、`decode`，`PopKeyBuilder.buildKey`。
* 状态对象自带快照与恢复：`QueueOffset.getSnapshot()` 和 `restoreFrom(String)`，一行代码就能测往返。
* 函数参数当接缝：`LatencyFaultToleranceImpl` 的构造函数收两个 lambda（`LatencyFaultToleranceImplTest`）。

难测的：

| 结构 | 例子 | 测试里的后果 |
|---|---|---|
| 阻塞重试 | `FileConsumeQueue.enqueue` 失败后 `ThreadUtil.sleep(1000)`（`domain/consumequeue/file/FileConsumeQueue.java:87`），默认最多重试 30 次 | 失败一次真等 1 秒，走到头是 30 秒 |
| 后台线程循环 | 32 个 `ServiceThread` 子类，如 `CommitListener`、`GroupFlusher`、`AllocateMappedFileService` | 只能起线程再等 |
| 直接取时间 | `OrderLockCleaner:38`、`ConsumeQueueFlusher:71` 用 `System.currentTimeMillis()`；业务代码里没有 `java.time.Clock` | 过期、超时逻辑只能靠真等 |
| 构造里 new 依赖 | `FileConsumeQueue:257` new `DefaultMappedFileQueue`，`EnqueueThreadLocal:13` new `MessageEncoder` | 文件队列换不成假的 |
| 事后注入 | `EnqueueService:36` 的 `inject(CommitLogSynchronizer)` | 依赖指向 server 层，在架构测试的已知违规清单里 |

`ThreadUtil.sleep` 是 wolf 里的静态方法（`cn.coderule.common.util.concurrent.ThreadUtil`），本仓库没有为它开接缝：静态调用没法用构造注入替换，源码也不在本仓库。能替换它的只有 Mockito 的 `mockStatic`，全仓只有 `GrpcConsumerListenerTest` 对自家的 `ChannelHelper`、`GrpcChannel` 用过，没人对 `ThreadUtil` 用过。它被中断时只打日志、不恢复中断标志，返回值也没人看，所以从外面中断线程停不下重试循环。

### 2.7 命名三代并存

| 模块 | `@Test` | `testXxx` | `xxx_ShouldYyy` | 行为句式 |
|---|---|---|---|---|
| common | 535 | 122 | 0 | 413 |
| rpc | 472 | 216 | 121 | 135 |
| registry | 56 | 56 | 0 | 0 |
| store | 793 | 639 | 96 | 58 |
| broker | 818 | 499 | 77 | 242 |
| 合计 | 2,674 | 1,532 | 294 | 848 |

HEAD 数字。三种风格的样例：`testGetOpaque`（`RpcCommandTest`）、`constructor_ShouldCreateService`（`TransactionServiceTest`）、`shutdownFlushesEveryMappedFileAndSavesSnapshot`（`ConsumeQueueFlusherTest`）。

* `testXxx` 占 57%，上游 RocketMQ 是 82%，这个习惯是移植带来的。registry 全是这一种。
* 行为句式占 32%，集中在 common（77%）和 broker（30%），store 只有 7%。
* `xxx_ShouldYyy` 有 294 个，其中 68 个是 `constructor_ShouldXxx`，断言的内容是"new 出来的对象不是 null"。

### 2.8 案例库

正面：

* **回归测试分两层。** 本周修刷盘水位回退：`DefaultMappedFileQueueTest` 直测机制（两个满文件，第三次 flush 水位不动），`ConsumeQueueFlusherTest` 测场景（shutdown 之后水位停在末文件末尾）。原有用例只覆盖"末文件没写满"，所以没抓到。未提交；旧代码上的失败是按逻辑推演的，没有实跑。
* **棘轮。** `test/architecture` 每条规则断言"实际违规集合等于已知清单"，新增和消失都报错。
* **装配快照对比。** `DomainHarness.initializeTarget()` 把"某个 Bootstrap 注册了什么"变成可断言的差集。
* **有界等待。** `GroupFlusherTest` 用带超时的 `future.get`，`finally` 里关闭线程。

反面：

* **不可能失败的测试。** `TransactionServiceTest` 全文只有一个用例：

  ```java
  @Test
  void constructor_ShouldCreateService() {
      TransactionController controller = mock(TransactionController.class);
      TransactionService service = new TransactionService(controller);
      assertNotNull(service);
  }
  ```

  同类的还有 `AbstractStoreClientTest.constructor_ShouldSetAddressAndRpcClient`，断言 getter 返回构造参数。
* **写死的路径。** `DefaultMappedFileQueueTest:456、470、483` 三个用例用 `"/tmp/test"`，互相共用目录，也和别的运行共用。
* **固定等待。** `CommitListenerTest:89-95`、`DispatchManagerTest:64-101` 在起线程和停线程之后 `Thread.sleep(50)` 到 `(100)`。
* **注释里承认的简化。** `DefaultMappedFileQueueTest:106、245` 的注释写着"简化测试"，对应的检查被跳过，或者缩成了 `assertDoesNotThrow`。
* **假绿的历史。** 2026-12-11 的记录：`MessageServiceTest` 的 mock 只设了 status，被 `MessageBO.isValid()` 判为无效，测试通过但没走到目标分支。现在的写法在 `:56-57` 同时设 status 和 `messageLength`。
* **测试与被测类不同包。** `FileCheckpointStoreTest` 的包名还是重构前的 `common/server/store/checkpoint/store/`，被测类已经在 `common/domain/offset/checkpoint/store/`。

## 三、对照

| 判据 | WolfMQ 现状 | 判定 |
|---|---|---|
| 1.1 隔离 | 55 个文件用 `@TempDir`；3 个用例写死 `/tmp/test` | 基本做到 |
| 1.1 快 | store 全量 803 条（工作区）实测合计 15.4 秒，其中 52 个类用真实 mmap 文件 | 做到 |
| 1.1 定位 | 命名三代并存，`testXxx` 占 57% | 部分 |
| 1.2 验证方式 | `assert*` 约 4,900 处，`verify(` 449 处 | 状态验证为主 |
| 1.4 自验证 | 68 个 `constructor_ShouldXxx`；34 个文件有 `assertNotNull(service)` 式的断言 | 债务 |
| 1.4 可重复 | 业务模块 13 个测试文件含 `Thread.sleep`，其中一部分是在测超时本身，其余是等后台线程 | 债务 |
| 1.6 接缝 | 构造注入是默认写法，契约可以替换；没有时间接缝，阻塞重试没有接缝 | 做到一半 |
| 1.6 度量 | 没有 jacoco、pitest | 缺口 |
| 契约测试复用 | 多实现之间没有共享的契约测试 | 缺口 |
| 1.8 约定守护 | 架构守护 11 个 `@Test`，装配契约测试 59 个 | 进行中，未提交 |
| 1.5 分层 | 机制清晰；进程内集成默认不跑 | 缺触发约定 |

契约测试的缺口：

| 契约 | 实现 | 有直接测试的实现 |
|---|---|---|
| `CheckpointStore` | File、Mmap、Rocksdb、Memory | File |
| `ConsumeQueue` | File、Rocksdb、Cloud、Error | File、Error |
| `CommitLogLock` | Spin、Reentrant | Spin |

全仓没有找到跨实现的抽象测试基类或参数化契约测试。

## 四、与系列现有口径的出入

| 位置 | 现在的说法 | 实际 |
|---|---|---|
| 第 10 篇、地图第 10 条 | "守护规划中"，"`test/architecture` 模块还没有测试源码" | HEAD 属实。工作区已有 11 个 `@Test`，随默认构建执行（进行中） |
| 第 11 篇表格 | `architecture` 空壳 | 同上 |
| 第 11 篇表格 | `quality` 有 | 没有 Java 源码 |
| 第 11 篇表格 | e2e 13 个测试类 | `src/test` 下 12 个文件 |
| 第 11 篇 | `common/testing/` 提供六个跨模块 Mock | 六个属实，三个零引用。在用的是 `ConfigMock`、`MessageMock`、`QueueMock` |
| 第 11 篇 | "各业务模块内部还有大量 `Base*IntegrationTest` 基类" | 只有 store 的四个 |
| 第 11 篇 | Checkpoint 有 Memory 实现，测试不用落盘 | 属实。但 `MemoryCheckpointStore` 自己没有以它为被测对象的测试 |
| 第 9 篇 | "接口先行的收益在测试" | 兑现的是可替换；契约测试复用没有做 |

## 五、RocketMQ 对照数据

rocketmq-comment `29802331a`：

| 模块 | 主代码行 | 测试文件 | `@Test` | 测试行 | 测试 / 主代码 | Mockito 文件 | 含 sleep 或 Awaitility 的文件 | `testXxx` 占比 |
|---|---|---|---|---|---|---|---|---|
| common | 17,855 | 69 | 353 | 5,711 | 0.32 | 1 | 3 | 80% |
| store | 39,909 | 77 | 393 | 15,590 | 0.39 | 21 | 27 | 89% |
| broker | 43,687 | 116 | 959 | 27,521 | 0.63 | 91 | 20 | 81% |

* 上游全部是 JUnit 4（`org.junit.Test` 254 处，没有 Jupiter）。JUnit 4 没有 `@TempDir`，临时目录靠 `TestUtils.createBaseDir` 手工建删。
* 上游把等待收进了工具：`StoreTestUtil.waitCommitLogReput` 有 27 处调用。
* rocketmq-comment 是注释版，主代码行数含大量注释，比例只能看量级。

## 六、选题建议

每个候选按系列约定给观点、支撑、对照。排序是建议的写作顺序。

**候选 1：不可能失败的测试**

* 观点：测试的数量不等于保护。判据是一句话说得出"它失败时说明什么"。
* 支撑：68 个 `constructor_ShouldXxx`；`TransactionServiceTest` 全文一个 `assertNotNull`；`MessageServiceTest` 的假绿史；全仓没有突变测试工具。
* 对照：上游 1,700 个 `@Test` 里 82% 是 `testXxx`，命名习惯随代码一起移植了过来。
* 素材：2.7、2.8。
* 优点：素材全是已提交代码，不依赖进行中的模块。

**候选 2：单测慢不慢，看等待，不看 IO**

* 观点：把单测变慢、变抖的不是真实文件，是等待。
* 支撑：store 52 个类用真实 mmap 文件，803 条合计 15.4 秒（工作区）；`CommitListenerTest`、`DispatchManagerTest` 一轮起停固定等 50 到 100 毫秒；生产侧 `FileConsumeQueue.enqueue` 失败重试每次真等 1 秒。
* 对照：上游 store 测试 77 个文件里 27 个含等待，但收进了 `StoreTestUtil.waitCommitLogReput`。
* 素材：`Await`、`GroupFlusherTest`、1.7 的手段阶梯、2.6 难测的五种结构。
* 落点：新篇，或作为第 5 篇（ServiceThread）的后半。

**候选 3：接口的测试收益有两半**

* 观点：接口给测试的收益有两种，让协作者可替换，让多个实现共用一份契约测试。WolfMQ 兑现了前一种，后一种是空白。
* 支撑：约一半测试文件用 Mockito；`MappedFileQueue`、`CheckpointStore`、`CommitLogFacade` 被直接 mock；第三节的契约测试缺口表。
* 对照：上游 `MessageStore` 的插件机制怎么测，还没核对。
* 素材：`test/architecture` 里 `@ParameterizedTest` 加 `@MethodSource` 的写法可以直接照搬。
* 与第 9 篇的关系：那一句"接口先行的收益在测试"需要改成两半的说法。

**候选 4：约定变成测试**

* 观点：第 10 篇说约定要靠机制守。现在机制有两件：ArchUnit 棘轮守依赖方向，`DomainHarness` 守装配顺序。
* 支撑：3 个规则类 11 个 `@Test`；已知违规清单 6 项；13 个 `*BootstrapRegisterTest`。
* 对照：上游没有架构守护测试。
* 前置：两个模块都未提交，只能标「进行中」。

**修订：第 10、11 篇的口径**

第四节列的八处出入。成本最低，建议最先做。

## 七、动笔前要核实的事

* 引用出处：FIRST 的出处和 Timely 一项的补充者；Rauch 那句话的原始出处；Spotify 蜂巢文章的作者与年份。本文没有给原文引语，引用前逐条核对。
* 工作区数字：`test/architecture`、`test/integration`、offset 测试提交后，用附录的命令重跑一遍。
* 耗时只实测了 store。15.4 秒是 surefire 报告里各用例耗时之和，不含编译和 fork 进程启动。其余四个模块没有测。
* `when(`、`verify(`、`assert*(` 是文本计数，`verify(` 可能混入少量同名的非 Mockito 方法。
* `MessageServiceTest` 假绿的历史来自 2026-12-11 的工作记录。文章里引用前，用 `git log -S "setMessageLength"` 找到当时的修复提交。
* `FlushManager` 的几个实现各自有没有测试，没有核对。

## 附录：采集命令

在仓库根目录执行。HEAD 快照用 `git archive` 导出到临时目录，不要用 `git stash`。

```sh
# HEAD 快照
SNAP=$(mktemp -d) && git archive HEAD common rpc registry store broker test | tar -x -C "$SNAP"

# 模块维度：主代码行、测试行、@Test、Mockito 文件、@TempDir 文件
m=store; R=.                      # 或 R=$SNAP
find $R/$m/src/main/java -name "*.java" -exec cat {} + | awk 'NF' | wc -l
find $R/$m/src/test -name "*.java" -exec cat {} + | awk 'NF' | wc -l
grep -r "@Test" $R/$m/src/test --include="*.java" | wc -l
grep -rl "org\.mockito" $R/$m/src/test --include="*.java" | wc -l
grep -rl "@TempDir" $R/$m/src/test --include="*.java" | wc -l

# @Test 的命名风格
for f in $(find $R/$m/src/test -name "*.java"); do
  awk '/@Test$/{t=1;next} t==1 && /void +[a-zA-Z]/ {n=$0; sub(/.*void +/,"",n); sub(/\(.*/,"",n);
       if (n ~ /^test[A-Z_]/) tx++; else bx++; t=0} END{print tx+0, bx+0}' "$f"
done
grep -rhE "void constructor_[A-Za-z]+\(" $R/$m/src/test --include="*.java" | wc -l
grep -rhE "^\s*void [a-z][A-Za-z]*_Should[A-Z][A-Za-z]*\(" $R/$m/src/test --include="*.java" | wc -l

# 验证方式、固定等待、标记
for k in "when\(" "verify\(" "assert[A-Z][A-Za-z]*\(" "Thread\.sleep" "@Tag" "@Disabled"; do
  echo "$k: $(grep -rhoE "$k" $R/$m/src/test --include="*.java" | wc -l)"
done

# 测试耗时（跑完之后读 surefire 报告）
awk '/^Tests run/ {s=$0; sub(/.*Time elapsed: /,"",s); sub(/ s.*/,"",s); t+=s} END{print t}' $m/target/surefire-reports/*.txt
```

## 相关笔记

* [测试支撑](../test-support.md)：正篇第 11 篇，讲框架把可测性设计进接缝。
* [深入分析：框架是什么？](what-is-framework.md)：四要素里的"测试支撑"。
* [头脑风暴：framework 涉及的内容](framework-contents.md)：关键词覆盖地图。
