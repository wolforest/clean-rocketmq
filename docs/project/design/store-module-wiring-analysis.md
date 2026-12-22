# Store 模块装配与 ApplicationContext 注册分析

- 分析对象：`store/src/main/java/com/wolfmq/store` 全模块（api / domain / infra / server 四层）
- 快照时点：2026-12-15（工作区快照，含未提交改动）
- 方法：全量扫描 `context.register(...)`（共 **41 处**）及其所在方法/生命周期阶段；阅读 `Store.java`、`ComponentRegister`、`HABootstrap`、`MQBootstrap`、`MetaBootstrap`、`ConsumeQueueBootstrap` 等驱动链
- 姊妹篇：[broker-module-wiring-analysis.md](broker-module-wiring-analysis.md)、[store-domain-dependency-analysis.md](store-domain-dependency-analysis.md)
- 守护：模块间与四层方向由 `test/architecture` 的 `ModuleDependencyTest`、`LayerDependencyTest` 固化（随默认构建执行）；注册清单与生命周期标志由 `test/integration` 的 `StoreWiringTest`、`StoreLifecycleWiringTest` 固化（显式运行）

## 结论摘要

1. **注册只发生在 T0 装配期与 T1 initialize 期；`start()` 里 0 处注册**——但有 **2 处 start 期 setter 注入**（`MetaBootstrap.start → DefaultTopicService.inject`、`MQBootstrap.start → EnqueueService.inject`），用于解决装配顺序满足不了的跨子系统依赖。这是 store 与 broker 最大的装配差异。
2. 依赖方向单向：**store → common / rpc**（registry 经 rpc 间接）；**store 不依赖 broker**，反而被 broker 依赖（`EmbedStoreBootstrap → Store`，broker 报告 §一）。
3. 装配顺序经过精心排列：domain 内部 offset→meta→commitlog→dispatcher→consumequeue→index→messagequeue→timer，每一项都为后面的 `getBean` 供料；仅有的两处顺序不可满足（meta 需要 consumequeue 的产物、MQ 需要 server.ha 的产物）统一推迟到 start 期注入。
4. **MQBootstrap 手工嵌套驱动 AckBootstrap**（initialize/start/shutdown 三段都手动调，不进 LifecycleManager）——store 里唯一不经过 manager 的子 Bootstrap。

## 一、模块间依赖全景

| 依赖边 | 条数 / 位置 | 说明 |
|---|---|---|
| store → common | 全模块最重（domain 各包 5~72 条） | 模型/水位/checkpoint/派发 SPI 全在 common |
| store.server.rpc → rpc | 38 | RPC 服务端协议栈 |
| store.server.bootstrap → rpc | 5 | `NettyClient` + `StoreRegister` 的 registry 客户端 |
| store.server.ha → rpc | 1 | HA 连接 |
| store.server.bootstrap → **server.ha / server.rpc** | 1 / 1 | ComponentRegister 装配它们 |
| store.server.ha → server.bootstrap | 2 | `HABootstrap`/`ClusterService` 用 `StoreRegister` |
| broker / rpc / registry → store | broker 1 条（EmbedStoreBootstrap→Store，见 broker 报告）；rpc/registry 0 | |

## 二、四层依赖（api / infra / domain / server）

```mermaid
graph TD
    ST["Store 网关"] --> CI["server.bootstrap: ContextInitializer<br/>ComponentRegister / StoreRegister / StoreCheckpoint"]
    CI --> INFRA["infra: Scheduler / MappedFileService<br/>TransientPool / NettyClient"]
    CI --> BOOT["domain 8 Bootstrap<br/>Offset→Meta→CommitLog→Dispatcher→<br/>ConsumeQueue→Index→MQ→Timer"]
    BOOT --> DOM["domain 子服务"]
    DOM --> API["api 7 个 StoreImpl<br/>（实现 common 的存储 SPI）"]
    DOM --> IF2["infra.file / memory / rocksdb / cloud"]
    CI --> HA["server.ha: HABootstrap/HAService<br/>ClusterService / CommitLogSynchronizer"]
    CI --> RPCB["server.rpc: RpcBootstrap"]
    DOM -.->|"EnqueueService / MQBootstrap(经inject)"| HA
    DOM -.->|"MetaBootstrap / DefaultTopicService(经inject)"| CI
    API -.->|"common SPI 实现"| COM["common"]
```

| 边 | 条数 | 关键证据 |
|---|---|---|
| server.bootstrap → domain | 8 | ComponentRegister import 8 个 Bootstrap |
| server.bootstrap → infra | 2 | `AllocateMappedFileService`、`TransientPool` |
| api → domain | 5 | `CommitLogFacade`、`ConsumeQueueFacade`、`AckService`(MQStoreImpl)、`TimerService` |
| api → common | 39 | 实现的 SPI 接口 + DTO |
| domain → infra.file/memory | 8+ | mmap 文件栈（见 domain 报告 §4.1） |
| domain → server（上行） | 3 | `EnqueueService`、`MQBootstrap` → `server.ha.CommitLogSynchronizer`；`MetaBootstrap`、`DefaultTopicService` → `server.bootstrap.StoreRegister`。共 4 个类，运行期经 start 期 inject 解耦 |
| infra.file → infra.memory | 3 | mmap 栈内部分层 |
| infra.rocksdb → common.foundation | 5 | `KVDatabase` SPI |

## 三、启动驱动链

`Store.main → initialize()`（`Store.java:59`）：

1. `ContextInitializer.init(configLoader, context)`：注册 `StoreConfig`（T0）。
2. `initStoreState()`：注册 `StoreState`（T0，`shutdownSuccessfully` 取自 ShutdownLock——上次是否干净停机）。
3. `ComponentRegister(context).register()`：先 `context.register(this)`，再 `execute()` 按 **lib → infra → domain → server** 装配：
   - **lib**：`EventBus`（仅 context）
   - **infra**：`NettyClient`（仅 context）→ `ServerScheduler`（context + manager，commit 4067fba40 由 StoreScheduler 改名）→ `TransientPool`（条件 `enableTransientPool`）+ `AllocateMappedFileService`（context + manager）→ `StoreRegister`（context + manager）
   - **domain**：`OffsetBootstrap` → `MetaBootstrap` → `CommitLogBootstrap` → `DispatcherBootstrap` → `ConsumeQueueBootstrap` → `IndexBootstrap` → `MQBootstrap` → `TimerBootstrap`（仅 manager）
   - **server**：`RpcBootstrap` → `HABootstrap`（仅 manager）
4. `manager.initialize()` 按装配顺序逐个 initialize。

`start()`（`Store.java:72`）：加 StartupLock/ShutdownLock → `manager.start()` → `storeState.setServing(true)`。
`shutdown()`：`setServing(false)` → `manager.shutdown()`（逆序）→ 解锁。

### 装配顺序的正确性论证（getBean 供料链）

| 消费方 initialize 需要 | 供给方 | 装配序是否满足 |
|---|---|---|
| `StoreState` | Store T0（manager 之外） | ✓ |
| `QueueProgress`、`ConsumerOffsetService` | OffsetBootstrap（domain 第 1） | ✓ 供 Meta / ConsumeQueueRecovery / Dispatcher |
| `TopicService` | MetaBootstrap（第 2） | ✓ 供 ConsumeQueueFactory / StoreRegister(经 lambda 延迟) |
| `CommitLogManager` | CommitLogBootstrap（第 3） | ✓ 供 DispatcherBootstrap（第 4） |
| `CommitHandlerManager` | DispatcherBootstrap（第 4） | ✓ 供 ConsumeQueue(5)/Index(6) 注册 handler |
| `ConsumeQueueFacade` | ConsumeQueueBootstrap（第 5） | ✓ 供 MQBootstrap（第 7）；✗ 对 MetaBootstrap（第 2）→ **start 期注入** |
| `MessageService` | MQBootstrap（第 7） | ✓ 供 TimerBootstrap（第 8） |
| `CommitLogSynchronizer` | HABootstrap（server，最后） | ✗ 对 MQBootstrap.start → **start 期注入**（HABootstrap 的 initialize 仍早于一切 start，因为 manager 是"全部 initialize 完才统一 start"） |

## 四、ApplicationContext 注册清单（41 处）

### T0 装配期（9 处）

| 对象 | 键 | 注册者 | 纳管 | 条件/备注 |
|---|---|---|---|---|
| StoreConfig | 默认 | ContextInitializer L32 | ✗ | |
| StoreState | 默认 | Store.initStoreState L117 | ✗ | 干净停机标志 |
| ComponentRegister 自身 | 默认 | ComponentRegister.register L32 | ✗ | |
| EventBus | 默认 | registerLib L48 | ✗ | |
| NettyClient | 默认 | registerNettyClient L79 | ✗ | |
| ServerScheduler | `ServerScheduler.class` | registerScheduler L87 | ✓ | |
| TransientPool | 默认 | registerMappedFileService L136 | ✓ | `enableTransientPool` |
| AllocateMappedFileService | 默认 | L141 | ✓ | 持 transientPool（可为 null） |
| StoreRegister | 默认 | registerRegistry L153 | ✓ | 持 NettyClient + `() -> getBean(TopicService)` 供应者（**lambda 延迟解析**，避开装配序） |

### T1 initialize 期（32 处）

**domain.OffsetBootstrap**（4 处）：

| 对象 | 键 | 位置 | 备注 |
|---|---|---|---|
| DefaultQueueProgress | `QueueProgress.class` | registerQueueProgress L96 | 4 参构造（含 `IndexOffsetManager`，2026-12-17/18 接线；**IndexOffsetManager 本身不注册**，只能经 QueueProgress 到达）；带 shutdownSuccessfully 标志 |
| DefaultConsumerOffsetService | `ConsumerOffsetService.class` | registerConsumerOffset L68 | 随后 `offsetService.load()` |
| ConsumeOffsetStoreImpl | **API + 默认 双注册** | L71 / L72 | |

**domain.MetaBootstrap**（7 处）：

| 对象 | 键 | 位置 | 备注 |
|---|---|---|---|
| DefaultTopicService | `TopicService.class` | initTopic L62 | 随后 `load()` |
| TopicStoreImpl | API L67 + 默认 L68 | | |
| DefaultSubscriptionService | `SubscriptionService.class` | initSubscription L77 | `load()` |
| SubscriptionStoreImpl | API L82 + 默认 L83 | | |
| DefaultConsumeOrderService | `ConsumeOrderService.class` | initConsumeOrder L92 | `load()`；shutdown 时三个 service 逆序 `store()` |

**domain.CommitLogBootstrap**（3 处）：CommitLogManager（initLogManager L58）、CommitLogFacade（L35）、CommitLogStoreImpl → `CommitLogStore.class` **仅 API**（registerAPI L71）。

**domain.DispatcherBootstrap**（2 处）：CommitHandlerManager（L31）、DispatchManager（L36，initialize 内即创建 per-shard `CommitListener` 列表）。

**domain.ConsumeQueueBootstrap**（1 处）：ConsumeQueueFacade（initConsumeQueue L65）；`createAll()` 现为空方法（2026-12-18 快照，队列改为首次访问时经 `getOrCreate` 懒创建），空队列上 `loader.load()`/`recovery.recover()` 直接返回；`registerDispatchHandler()`（handler 只进 CommitHandlerManager，不进 context）。start 只 `flusher.start()`。

**domain.IndexBootstrap**（1 处）：FileIndexService → `FileIndexService.class`（L51）；IndexCommitHandler 经 `handlerManager.register`（L57）。

**domain.MQBootstrap**（8 处，另嵌套驱动 AckBootstrap 注册 2 处）：

| 对象 | 键 | 位置 | 备注 |
|---|---|---|---|
| DequeueLock / InflightCounter | 默认 | L48 / L49 | |
| EnqueueService | `EnqueueService.class` | initPubService L94 | |
| MessageService | `MessageService.class` | L95 | |
| AckService / InvisibleService | 默认 | 嵌套 AckBootstrap L81 / L93 | **AckBootstrap 由 MQBootstrap 手工驱动**（`initAckManager` 调其 initialize；start/shutdown 同样手工），不进 manager |
| OffsetService | `OffsetService.class` | initSubService L110 | |
| DequeueService | `DequeueService.class` | L115 | |
| DefaultMQService | `MQService.class` | L118 | |
| MQStoreImpl | `MQStore.class` **仅 API** | initMQManager L79 | |

**domain.TimerBootstrap**（3 处）：TimerService（L31）、TimerStoreImpl → API L34 + 默认 L35。

**server.ha.HABootstrap**（1 处）：CommitLogSynchronizer（L26，供 MQBootstrap.start 注入）；`clusterService` 仅字段持有（不注册、不纳管），start/shutdown 手动调。

**server.rpc.RpcBootstrap**（0 处）：自管理 RPC server，无注册。

### T2 start() 期：0 处注册，2 处跨阶段注入

| 注入 | 位置 | 为什么必须在 start |
|---|---|---|
| `DefaultTopicService.inject(ConsumeQueueFacade, StoreRegister)` | MetaBootstrap.start → injectDependency L40-55 | ConsumeQueueFacade 由第 5 位的 ConsumeQueueBootstrap 注册，晚于 Meta 的 initialize（第 2 位） |
| `EnqueueService.inject(CommitLogSynchronizer)` | MQBootstrap.start L58-61 | CommitLogSynchronizer 由 server 段的 HABootstrap 注册，晚于 MQ 的 initialize |

两者的成立前提：**LifecycleManager 先跑完全部 initialize、再统一跑 start**——所以"晚辈"的 initialize 产物对"前辈"的 start 一定可见。

## 五、阶段划分规律（与 broker 对照）

| 阶段 | broker | store |
|---|---|---|
| T0 装配期 | 6 处（配置/EventBus/NettyClient/注册中心件） | 9 处（另含 StoreState、Scheduler、文件服务、StoreRegister） |
| T1 initialize | 33 处 | 32 处（含 1 个嵌套 Bootstrap 的 2 处） |
| T2 start 注册 | **0** | **0** |
| start 期注入 | 无（装配序已够） | **2 处 inject**（meta←consumequeue、MQ←HA） |
| 嵌套 Bootstrap | 无（各子域 Bootstrap 平级，由 ConsumerBootstrap 等按序驱动，仍走 manager） | AckBootstrap（MQBootstrap 手工驱动，绕过 manager） |
| 键风格 | 业务服务默认键 + Controller 走 API 命名空间 | 同左，但 **API/默认双注册 3 处、仅 API 2 处**，不对称 |

## 六、观察点

1. **双命名空间不对称**：TopicStoreImpl/SubscriptionStoreImpl/ConsumeOffsetStoreImpl/TimerStoreImpl 都是 API+默认双注册，而 MQStoreImpl（MQBootstrap L79）和 CommitLogStoreImpl（CommitLogBootstrap L71）只注册了 API 命名空间。任何用默认键 `getBean(MQStore.class/CommitLogStore.class)` 的代码会拿不到（或拿到别的实现）——检索时需按命名空间区分。
2. **StoreRegister 的 TopicService 用 lambda 延迟解析**（ComponentRegister L149）：StoreRegister 在 infra 段创建，TopicService 要等 Meta 初始化后才存在，供应者函数把解析推迟到使用时——这是除 start 注入之外的第三种顺序解法。
3. **HABootstrap.initialize 里 `clusterService` 只创建不纳管**：它的生命周期由 HABootstrap 手动 start/shutdown，ClusterService 内部线程不受 manager 逆序关闭保护的范围约束（关闭顺序取决于 HABootstrap 在 manager 中的位置）。
4. **ConsumeQueueBootstrap.initialize 已不再"重"**（2026-12-18 更新，原为 createAll 建队列文件 + load + recover 的集中点）：`createAll()` 变成空方法，队列懒创建后，启动耗时与恢复正确性集中在首次派发/读取路径（对照 domain 报告 §6 的进行中重构）。
5. **`TimerService.initialize()` 从未被任何链路驱动**：TimerBootstrap.initialize 不调它、TimerService 不进 LifecycleManager、`context.register` 不触发 initialize——`DefaultTimer.initialize()` 里的 `timerLog.load()` 全链路都不会执行，定时恢复依赖它时即为缺陷。
6. **Store 网关自身不注册自己**（对照 broker：ComponentRegister 也不注册；store 侧 ComponentRegister 唯一 `context.register(this)`），`Store` 对象经 `Store.getContext()` 暴露给 broker 的 EmbedStoreBootstrap 使用。
