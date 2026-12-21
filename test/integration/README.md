# wolfmq-integration：模块依赖的集成测试

在进程内启动真实的 store / broker，验证 `docs/project/design/` 四份依赖报告里的事实在运行期成立：注册了什么、在哪个生命周期阶段注册、依赖的方向规则，以及依赖链路真的接得通。**不改生产代码**，也不依赖外部集群。

依赖方向的静态规则在 `test/architecture`（ArchUnit，随默认构建执行）。

## 用例

| 包 / 类 | 验证内容 | 依据 |
|---|---|---|
| `store/StoreWiringTest` | API 命名空间恰好 6 个 store SPI；默认命名空间含全部装配注册的 bean；`start()` 不新增也不替换任何注册；已知不对称：`MQStore`、`CommitLogStore` 只在 API 命名空间 | store-module-wiring-analysis.md |
| `store/StoreLifecycleWiringTest` | `isServing` 与 abort 文件随阶段变化；干净停机后重启标记为 clean，留有 abort 文件则 unclean；无残留派发线程；自定义 rootDir 的目录齐备 | 同上 |
| `store/StoreMessageRoundTripTest` | 一条消息逐环节过 store：写路径（topic → enqueue → commitlog，按 commitOffset 读回）→ 派发（ConsumeQueue 索引，按 queueOffset 读回）→ 消费（dequeue + ack 落 revive 队列） | store-domain-dependency-analysis.md |
| `broker/BrokerWiringTest` | API 命名空间恰好 4 个 Controller；内嵌 store 的 6 个 SPI 被倒入**默认**命名空间；5 个 infra.store 门面、6 个 Embed 实现、domain 服务齐备；`start()` 不改变注册；已知缺口：`ConsumeOrderStore` 未注册 | broker-module-wiring-analysis.md |
| `broker/BrokerEmbeddedStoreRoundTripTest` | gRPC QueryRoute 可达；经 broker 的 `infra.store.MQStore` 门面写入内嵌 store 并读回——broker→store 跨模块依赖的运行期证明 | 同上 |
| `store/{offset,meta,commitlog,dispatcher,consumequeue,index,messagequeue,timer}/`、`broker/{route,transaction,producer,timer,consumer}/`（13 个 `BootstrapRegisterTest`，每域一个目录） | domain 层每个 Bootstrap 单独跑 `initialize()`，断言它向 `ApplicationContext` 注册的键与命名空间**恰好等于**报告清单（多注册、少注册、换键都红）；broker 的 `TimerBootstrap` 固化零注册，store 的 `MQStore`/`CommitLogStore` 固化仅 API 可达 | 两份装配报告 §四 |

每个类只启动一次（`@TestInstance(PER_CLASS)` + `@BeforeAll`），启动过程中记录 initialize 后、start 后两份注册快照供各用例断言。期望值来自报告，不是从运行结果反推的。

## 运行

默认不执行（进程内起 store/broker，一轮约 1 分钟）：

```sh
mvn -pl test/integration -am test \
    -Dtest='*WiringTest,*RoundTripTest,*BootstrapRegisterTest' \
    -Dsurefire.failIfNoSpecifiedTests=false
```

- 必须带 `-am`：本地仓库里的 `wolfmq-*` 构件是旧快照。若上游模块的测试源码恰在改版中间态编不过（如 2026-12-18 的 offset/position 改名），先 `mvn -pl common,rpc,registry,store,broker install -Dmaven.test.skip=true` 再不带 `-am` 跑。
- 类名后缀在全仓库唯一；用 `*IntegrationTest` 会连带跑上游模块里同名的用例。
- 跑完看 `target/surefire-reports` 的 Tests run 数，防止 `-Dtest` 空跑。
- 若有从模块 `target/classes` 启动的 broker（IDEA），`-am` 会重写它的类文件，先停掉再跑。分发包 jar 启动的不受影响。

## 与本机环境的隔离

- 临时目录（`@TempDir`）+ 随机端口。
- **`store.yml` 里的 `registryAddress` 指向一个无人监听的端口**。默认值是 `127.0.0.1:9876`，而默认 `groupNo` 就是 master，按默认配置起的 store 会注册到、并每秒心跳到本机恰好运行的真实 registry。`BrokerBootstrapSmokeTest` 仍是默认配置，本机有 registry 在跑时要留意。
- `TopicService.putTopic` 而不是 `saveTopic`：后者会向 registry 宣告 topic。

## 支撑类（`com.wolfmq.test.integration` 包，在 `src/main/java` 下）

支撑类不依赖 JUnit，放在 main 源码里（与 `test/e2e` 的 manager 先例一致）；该模块 `install`/`deploy` 均跳过，`distribution` 也不依赖它，不会进生产制品。

- `StoreProcess`：经公开生命周期起独立 store（`Store.getContext()` 可拿容器，不需要反射）。
- `BrokerProcess`：用自建 context 复刻 `Broker.initialize()` 的三步，便于做快照；`start()` 只启动组件管理器（`Broker.start()` 会 `System.exit`）。`Broker` 本身仍由 `BrokerBootstrapSmokeTest` 守护。
- `StoreDomainHarness` / `BrokerDomainHarness`（基类 `DomainHarness`）：按 `ComponentRegister` 的真实顺序构造 domain 前缀链，逐个跑 `initialize()`（`initializeUpTo` 排他、`initializeTarget` 返回前置快照）。前置只放 T0 最小根：store 无 NettyClient/StoreRegister/TransientPool；broker 双 store 开关全关、`RouteLoader` 只注册不连接——全程无网络、无 registry 连接，store Timer 的 timerwheel mmap 落在临时目录内。
- `ContextSnapshots`：容器的深拷贝快照。`getBeanMap(namespace)` 返回的是实时引用，直接比较永远是相等的。
- `TestConfigs` / `Await`：最小配置、随机端口、轮询等待。

## 已知缺口（`knownGap_` 用例固化，修好后把用例换成正向断言）

| 缺口 | 现状 |
|---|---|
| 停机后 remoting 端口仍监听 | `NettyServer.shutdown()` 只对事件循环组 `shutdownGracefully()`，不关监听 channel。实测 `Store.shutdown()` 返回 60 秒后端口仍在 |
| broker 的 `ConsumeOrderStore` 未接线 | 门面与 Embed/Remote 实现都在，无人注册；store 侧的 `ConsumeOrderService` 是注册了的 |

## 当前状态（2026-12-18，工作区含未提交改动）

- `StoreMessageRoundTripTest.dispatch_ShouldIndex...` 仍红，根因随重构移动：`QueueOffset.getSnapshot`（`QueueOffset.java:63`）对 null 槽位抛 NPE，把 `ConsumeQueueFlusher` 线程打死（从未分配过的系统 topic 队列一进快照就炸）→ 刷盘/派发水位不再前进，`get(offset)` 按水位判回 `NO_MATCHED_MESSAGE`。用例按预期行为断言，生产侧补上 null 槽位处理后自动变绿。
- ~~dequeue+ack 两条~~ 已随 commit 8952c47a6 / 74b54a00b（队列偏移从 QueueProgress 快照恢复 + index commit offset 严格越过）转绿。
- ~~自定义 `rootDir` 时 store 目录不创建~~ **已修复**（commit ff0ebeaff，`setRootDir` 重建 `StorePath`；yml 经 snakeyaml 走 setter 同样生效）：`knownGap_` 用例已按约定转成正向断言 `rootDirFromYml_ShouldGetItsStoreDirectoriesCreated`。
- broker 的 `domain/meta` 子域已更名 `domain/route`、`MetaBootstrap`→`RouteBootstrap`（未提交）：`broker/route/RouteBootstrapRegisterTest` 与 architecture 的 `BROKER_ALLOWED` 已按新名固化，注册清单本身无变化。
