# 案例库：测试、缺陷与实验档案

> 测试实践 · 工作笔记 · 2026-12-21 · [目录](README.md) · 对照：[WolfMQ 实践全景](wolfmq-testing-practice-map.md)

目的：书里的案例从哪来。三条来源：可以直接读的测试，工作记录里的缺陷与事故，基准实验档案。每条按十三个维度归类，并标注状态。

状态：✅ 本次核实，读过代码或跑过命令　📝 工作记录，来自此前会话，动笔前按提交复核

路径省略 `src/test/java/com/wolfmq/` 前缀。

## 结论

1. **正面案例够撑起三章**：恢复、守护、性能。反面案例集中在判据与等待两个维度。
2. **缺陷案例里最值钱的一类是"单元测试抓不到的缺陷"。** 分发线程从未启动、启动装配缺陷八处、端口就绪不等于已注册，这类问题只有装配层和系统层的测试能抓住，是"层次"一章最硬的论据。
3. **缺陷案例全部还是工作记录。** 本次一条都没有复核，是动笔前最大的一块准备工作。
4. **基准档案的价值在方法不在数字。** 干扰识别、复跑判据、防空写自检，每条都能独立成节。

## 一、可引用的测试

### 正面

| 案例 | 位置 | 维度 | 为什么值得写 | 状态 |
|---|---|---|---|---|
| 恢复测试的状态矩阵 | `store/domain/consumequeue/it/ConsumeQueueRecoveryIntegrationTest` | D2 D6 | 19 个场景：干净关机信任进度、异常退出扫描、进度文件过期、半截单元截断、空文件清理。助手 `seed`、`saveProgress`、`restart` 搭出运行、存档、重启三段式 | ✅ |
| 恢复决策表 | `store/domain/commitlog/file/CommitLogRecoveryTest` | D3 | 7 个用例全用 mock，测"信任存档还是回退扫描"的四个分支：干净关机、崩溃、存档缺失取末三个文件、满文件边界 | ✅ |
| 组提交刷盘 | `store/domain/commitlog/flush/GroupFlusherTest` | D5 | 起真实线程，`future().get(5, SECONDS)` 有界等待，`doAnswer` 控制水位第 3 次才推进，超时用例断言水位不前进 | ✅ |
| 棘轮 | `test/architecture` 的 `support/DependencyRule` 与三个规则类 | D9 | 实际违规集合必须等于已知清单，新增与消失都报错；棘轮引擎自己有一条自测 | ✅ |
| 装配快照 | `test/integration` 的 `DomainHarness`、`ContextSnapshots`，13 个 `*BootstrapRegisterTest` | D1 D9 | `getBeanMap` 返回实时引用，直接比永远相等，所以先深拷贝再按身份比较。每个 Bootstrap 注册了什么变成一个可断言的差集 | ✅ |
| 三条回环 | `test/integration` 的 `StoreMessageRoundTripTest`、`BrokerEmbeddedStoreRoundTripTest` | D1 | 写路径、分发路径、消费路径各一条回环；后者经 broker 门面写内嵌 store 再读回，是 broker 到 store 那条唯一依赖边的运行期证明 | ✅ 存在与方法数；分发一条在 12-18 的记录里是红的 |
| 已知缺口用例 | `BrokerWiringTest.knownGap_ConsumeOrderStore_ShouldNotBeRegistered`、`StoreLifecycleWiringTest.knownGap_AfterShutdown_TheRemotingPortKeepsListening` | D6 D10 | 把已知缺口写成测试，注释写明修好后换正向断言。已有转正先例 `rootDirFromYml_ShouldGetItsStoreDirectoriesCreated` | ✅ |
| 嵌套分组 | `broker/domain/consumer/ConsumerFlowIntegrationTest` | D2 | 全仓唯一用 `@Nested` 的文件，9 个嵌套类 45 个用例，含可见时间的上下界校验 | ✅ |
| 消息守恒 | `test/e2e` 的 `pubsub/PubSubTest` | D0 | 发 100 条，latch 等消费满，断言收到的 id 集合等于发出的 id 集合 | ✅ |
| 事务不变量 | `broker/domain/transaction/TransactionFlowIntegrationTest` 的 `commitService_onFailure_shouldNotDeletePrepareMessage` | D0 | 提交失败不删 prepare 消息，断言的是一条业务不变量 | ✅ 方法名 |
| 不靠等待的时间测试 | `common/domain/cluster/selector/LatencyFaultToleranceImplTest` 的 `updateFaultItem_withDuration_availableAfterDurationExpires` | D5 | 把时长当输入传进去，不用真等 | ✅ 方法名 |
| 文件满的边界 | `ConsumeQueueRecoveryIntegrationTest.keepsFileFullWhenLastUnitEndsTheFile`、`CommitLogRecoveryTest.cleanShutdownHandlesFullFileBoundary` | D2 | 同一个差一问题在集成层和单元层各测一遍 | ✅ 方法名 |
| 刷盘水位恢复 | `store/domain/commitlog/it/CommitLogFlushIntegrationTest` 的 `testRecoveryRestoresFlushWatermark` | D1 D6 | 写到滚动，关机，同目录重建，断言刷盘水位恢复 | ✅ 方法名 |

### 反面

| 案例 | 位置 | 维度 | 问题 | 状态 |
|---|---|---|---|---|
| 恒真断言族 | 全仓 | D0 D10 | 68 个 `constructor_ShouldXxx`，520 处 `assertNotNull(单个变量)`，247 处 `assertDoesNotThrow`，113 个名字带 `NotThrow` 的方法。数字见实践全景 4.1 | ✅ |
| 只断言不抛异常 | `store/domain/timer/wheel/TimerRecoverTest` | D0 | 全文一个用例，恢复之后对结果没有断言 | ✅ |
| 助手在手不用 | `store/domain/dispatcher/it/CommitListenerIntegrationTest` | D5 | 第 328 行有轮询助手 `awaitUntil`，只用了 3 次，另有 11 处 `Thread.sleep` | ✅ |
| 吞掉失败 | `test/e2e` 的 `pubsub/PubTest` | D0 | 发送失败 `catch (Throwable)` 只打日志，用例照样通过 | ✅ |
| 断言写在监听器里 | `test/e2e` 的 `OrderlyTest`、`DelayTest`、`CheckFailureTest` | D0 D5 | 顺序与延迟的断言在消费回调里；停止前硬等 10 到 40 秒 | ✅ |
| 写死的路径 | `store/infra/file/DefaultMappedFileQueueTest` | D11 | 三个用例共用 `/tmp/test`，跨运行共用目录 | ✅ |
| 测试与被测类不同包 | `common/server/store/checkpoint/store/FileCheckpointStoreTest` | D11 | 被测类已在 `common/domain/offset/checkpoint/store/`。一个方法里 11 处断言，失败时分不清是哪一处 | ✅ |
| 围着单例转 | `store/domain/consumequeue/error/ErrorConsumeQueueTest` | D0 | 12 个用例测一个空对象实现的单例，断言多为恒真 | ✅ 数量；价值判断是代理的 |
| suite 文件漏类 | `test/e2e` 的 `suite-admin.xml`、`suite-client.xml` | D11 | `ClusterTest` 与 `PubTest` 不在 suite 里 | ✅ |
| 孤儿文件 | `store/DetailedFlushPerformanceTest.class`、`store/FlushPerformanceTest.class` | D11 | 没有对应源码 | ✅ |
| 零引用夹具 | `common/testing/` 的 `BlockMock`、`SlotMock`、`ConsumeQueueMock` | D3 | 写了没人用 | ✅ |
| 空壳支撑类 | `test/e2e` 的 `manager/MessageManager` | D12 | 20 行的空类 | ✅ |

## 二、缺陷与事故

全部是工作记录，本次没有复核。动笔前每条要找到对应提交或复现步骤。

| 事件 | 当时怎么发现的 | 哪种测试本该抓住 | 维度 |
|---|---|---|---|
| 分发线程从未启动，`DispatcherBootstrap` 不调 `DispatchManager.initialize` | e2e 的 `PubSubTest` 消费不到，根因实证后才发现，另有七项次生缺陷 | 装配契约测试，启动冒烟 | D1 D9 |
| broker 启动时的容器装配缺陷八处 | 2026-11-28 冒烟测试 | 启动冒烟 | D1 |
| 末文件写满时刷盘水位回退 | 对照 RocketMQ 的刷盘流程评审，再补机制测试直测。原有用例只覆盖"末文件没写满" | 覆盖"满文件"边界的机制测试 | D2 D0 |
| 批量读取改造前，文件滚动后永久卡住、截断记录被派发 | 对照 `ReputMessageService` 评审；改造后实测暴露 | 文件滚动与截断的场景测试 | D0 D6 |
| `MessageServiceTest` 假绿：mock 只设了 status，被 `isValid()` 判为无效，通过但没走到目标分支 | 2026-12-11 的记录 | 期望值来自独立来源的断言 | D0 |
| 消息编码里 host 长度的三目接反（`d6a9afe4b`） | `FileCommitLogTest` 五例失败，`402adf079` 修复 | 线格式的黄金样例 | D0 |
| `QueueOffset.getSnapshot` 对空槽位抛空指针，打死 `ConsumeQueueFlusher` 线程 | 进程内集成的 `StoreMessageRoundTripTest` 派发一条变红。12-17 的评审已预警 | 覆盖"空分片"的契约测试 | D0 D7 |
| 测试基类的分片数是 100，实际装配是 2，空槽回退后数组越界 | 新契约一换就暴露。`BaseCommitListenerIntegrationTest.createQueueProgress` 已修 | 测试装配与生产装配对齐的 harness | D4 |
| 默认分片数 100 与实际 2 不一致，测试基类、多分片实现、基准三处各拿到不同的实例 | 12-21 排查后删除无参构造根治，七个调用点对齐（`8fc9d7103`、`015763175`，提交本次已核） | 同上。默认值是隐式装配 | D4 D3 |
| checkpoint 的 getter 从"无记录返回 null"改成恒返回非负值，随 `db3083f0b` 进了主干 | 2026-12-17 代码评审：干净关机又读不出有效存档时，恢复会把写入位置设回 0，新消息从第一个文件开头覆盖旧数据。mock 测试覆盖不到，因为 Mockito 对 mock 默认仍返回 null，恰好掩盖了契约的变化 | 用真实实现跑的契约测试；评审 | D0 D3 |
| 评审出五个 P0：快照对空槽位抛空指针，快照永不保存，`FileCheckpointStore` 的快照方法是空壳，恢复空转，回拨被只增的合并挡住 | 2026-12-17 代码评审。当时单测全绿，因为整条"存档、重启、恢复"的链路没有一条测试用生产装配跑过 | 按生产装配从存档到重启跑一遍的场景测试 | D6 D4 |
| e2e 注册抖动：端口就绪不等于已注册；心跳默认关闭，路由被驱逐 | e2e 偶发红。12-18 全绿 | 就绪探测，带超时的条件等待 | D5 D11 |

流程与环境：

| 事件 | 教训 | 维度 |
|---|---|---|
| 一次装配方式改动引出 12 个测试适配提交（12-18） | 测试知道装配细节太多，夹具没收拢。提交历史本次已核 | D3 D8 |
| `Await.java` 被 `rm -rf` 误删后按契约重建 | 没提交的测试资产随时可能丢 | D8 |
| 当时的 HEAD 从干净检出编不过：类名不一致，protobuf 生成源未入库 | 基线可构建性 | D11 |
| `.m2` 里的 jar 落后于工作区，基准测到了旧类 | 类路径快照 | D4 D11 |
| IDEA 起的 broker 跑在 `target/classes` 上，`mvn` 编译重写类文件后出现粘住的 `NoClassDefFoundError` | 环境干扰 | D11 |
| 一个坏测试堵死整个模块的测试编译，只能用 launcher 单跑 | 编译期耦合 | D11 |
| 带真实数据目录的集群启动，恢复约五分钟 | 恢复的性能是容量问题 | D7 |
| 反向验证改错了期望，恢复源码后没重跑，surefire 留下误导性的红报告 | 测试产物的卫生 | D11 |
| 本机默认配置起 store 会注册到真实注册中心 | 默认配置在测试里是隐患 | D11 |

## 三、基准实验档案

12 个基准在 `test/performance`，已提交的只有 map 家族四个。方法教训来自此前会话的记录。

| 基准 | 测什么 | 档案里沉淀的方法 | 状态 |
|---|---|---|---|
| `CounterBenchmark` | `AtomicLong`、`LongAdder`、`LongAccumulator` 的写竞争与一写多读 | include 正则要锚定，否则 `inc1` 匹配到 `inc16`；热路径不做字符串比较 | 📝 未提交 |
| `CounterMapBenchmark`、`MaxMapBenchmark`、`IntKeyCounterBenchmark`、`GetSetMapBenchmark` | 计数与高水位的四种容器选型 | 每线程单调递增的序列，避开 `Long` 缓存；include 用全名，防简名子串误配；受干扰的组合弃用取稳 | 📝 已提交 |
| `CommitLogLockBenchmark` | 自旋锁与可重入锁，三轮迭代 | 临界区时长参数化；park 的地板耗时先标定；判定真实崩塌要两次独立复跑同量级，且同场其他基准正常 | 📝 未提交 |
| `QueueBenchmark` | 三种队列在 15 种生产消费布局下的吞吐 | 超时与降级标注 | 📝 未提交 |
| `MappedFileInsertBenchmark` | mmap 与 FileChannel 的五条写入路径乘六个记录长度 | 每轮迭代校验写入内容，防止测到空写；背景负载抬高四成以上的数据作废 | 📝 未提交 |
| `BufferBenchmark`、`ByteBufAllocatorBenchmark`、`SegmentAllocateBenchmark`、`WolfBufferBenchmark` | 缓冲区分配与读写 | 按实现的真实释放语义计时 | 📝 未提交 |

通用教训：JMH 有全局文件锁，两个实例不能并跑；透传参数必须带 include，否则跑遍全部基准；异常不改变退出码；迭代级 teardown 抛异常后 trial 级 teardown 不再执行，建的文件会漏。

## 四、怎么用

每章挑一个正面、一个反面、一个缺陷。缺陷案例的叙述用四步：现象，当时怎么发现的，哪种测试本该抓住，后来补了什么。

第四步是动笔前要补的功课。上面多数缺陷只记录到"发现"，没有记录"后来有没有对应的回归测试"。
