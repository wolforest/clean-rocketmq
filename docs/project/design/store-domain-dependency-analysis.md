# Store 模块 domain 层依赖分析

- 分析对象：`store/src/main/java/com/wolfmq/store`（main 源码，约 100 个类 / 32 个包）
- 快照时点：2026-12-15（工作区快照，含未提交改动；dispatch 流水线重构进行中，见 §6）
- 方法：静态扫描全部源文件的 `import` 语句，按包聚合；**计数 = 跨包 import 条数**，不含同包引用
- 姊妹篇：[broker-domain-dependency-analysis.md](broker-domain-dependency-analysis.md)
- 守护：跨子域方向、`commitlog.file` 与门面的引用约束由 `test/architecture` 的 `SubDomainDependencyTest` 固化（棘轮式：新增违规、或修掉了已知违规清单里的项，都会失败）；写→派发→读回路由 `test/integration` 的 `StoreMessageRoundTripTest` 验证

## 结论摘要

1. domain 层 9 个子域，依赖结构由**一条写路径、一条读路径、一张 handler 网**构成：写入 `messagequeue.queue → commitlog 门面 → FileCommitLog`；派发 `dispatcher.dispatch → CommitHandlerManager → 各子域的 CommitHandler 实现`；读取 `messagequeue.queue → consumequeue 门面 + commitlog 门面`。timer 与 retention 是旁路子系统。
2. 跨子域依赖经由两类窄接缝：**门面类**（`CommitLogFacade`、`ConsumeQueueFacade`）与**派发 SPI**（common 中的 `CommitHandler`/`CommitEvent`，由 `CommitHandlerManager` 广播）。除此之外几乎没有横向 import。
3. 四处包间环：`messagequeue.queue ↔ ack`、`consumequeue.service ↔ file`、`timer.service ↔ wheel`、`commitlog.file` 内部（manager/flush 子系统互指）；另有 `store.api ↔ domain` 装配环（组合根模式）。
4. domain → server 的反向依赖共 **3 条边、4 个类**（与 `docs/article/framework/layering.md` 的"4 处"一致）：`EnqueueService`、`MQBootstrap` → `server.ha.CommitLogSynchronizer`（从机补洞、start 期注入），`MetaBootstrap`、`DefaultTopicService` → `server.bootstrap.StoreRegister`（建 topic 后向注册中心宣告）。
   > 更正（2026-12-16）：本条原写"一处"，是成文时列边命令的输出被截断漏了 meta 那条；现已用字节码级依赖（`test/architecture` 的 ArchUnit 规则）复核。
5. `dispatcher.dispatch` 直连 `commitlog.file`（`CommitLogManager`/`FileCommitLog`），绕过 `CommitLogFacade`——派发器要按文件批量读原始字节，属有意的性能路径，但它是 commitlog 门面抽象的唯一例外。

## 一、总体结构

```mermaid
graph TD
    subgraph 写路径
        EQ["messagequeue.queue.EnqueueService"] --> CLF["commitlog.CommitLogFacade"] --> CLM["commitlog.file.CommitLogManager"] --> FCL["FileCommitLog"]
        FCL --> FLSH["file.flush.*<br/>DefaultFlushManager → Flusher(Interval/Group)<br/>+ FlushWatcher + route 分片路由"]
    end
    subgraph 派发
        CLM --> DSP["dispatcher.dispatch<br/>DispatchManager → CommitListener×shard"]
        DSP --> CHM["dispatcher.CommitHandlerManager"]
        CHM --> CQH["consumequeue.ConsumeQueueCommitHandler"]
        CHM --> IH["index.IndexCommitHandler / FilterCommitHandler"]
        CHM --> LITE["litetopic.LiteTopicDispatcher"]
    end
    subgraph 读路径
        DEQ["messagequeue.queue.DequeueService"] --> MS2["MessageService"]
        MS2 --> CQF["consumequeue.service.ConsumeQueueFacade"] --> FCQ["consumequeue.file.FileConsumeQueue"]
        MS2 --> CLF2[CommitLogFacade]
    end
    CQH --> CQF
```

- **写路径**：`EnqueueService`（按 topic+queue 分片的 DispatchQueue，单写者）→ `CommitLogFacade.insert` → `CommitLogManager.selectByMessage`（route 分片）→ `FileCommitLog.insert`（算长→选文件→分配偏移→encode）；刷盘由 `file.flush` 子系统按 FlushType 分派（Sync/Interval/Group/Empty）。
- **派发**：`DispatchManager` 为每个 commitlog 分片建一个 `CommitListener`（原 CommitDispatcher，2026-12-13 改名），单线程按序读原始记录、解码后交给 `CommitHandlerManager` 广播给已注册 handler（`consumequeue`、`index`、`litetopic` 三处已在 Bootstrap 里 `handlerManager.register(handler)`，见 `ConsumeQueueBootstrap.java:86`、`IndexBootstrap.java:57`）。
- **读路径**：`DequeueService`/`MessageService` 先查 ConsumeQueue 拿 `QueueUnit`（queueOffset → commitOffset+size），再回 commitlog 取消息体。

## 二、包清单与依赖矩阵

| 子域 | 包（类数） | 职责 | 依赖的 domain 包 |
|---|---|---|---|
| commitlog | `commitlog`(2) `file`(4) `file/route`(2) `file/flush`(1) `file/flush/flusher`(4) `file/flush/manager`(4) `vo`(3) `cloud`(1) `benchmark`(2) | CommitLog 存储、分片路由、刷盘、值对象 | `vo`←`file`；`file`←`dispatcher.dispatch`、`messagequeue` 经门面 |
| consumequeue | `consumequeue`(2) `service`(3) `file`(4) `rocksdb`(1) `cloud`(1) `error`(1) | 队列索引：门面/工厂/注册表 + 4 种实现 | `service`↔`file`；根包 → `dispatcher.CommitHandlerManager` |
| dispatcher | `dispatcher`(2) `dispatch`(6) `litetopic`(1) | 派发流水线 | `dispatch` → `commitlog.file` |
| index | `index`(3) `file`(4) `rocksdb`(1) `memory`(1) `cloud`(1) | 消息索引（按 key/tag） | 根包 → `dispatcher.CommitHandlerManager`；`file` → `infra.file` |
| messagequeue | `messagequeue`(2) `queue`(4) `ack`(5) `offset`(2) | 存取编排：MQService 实现 | `queue` → `commitlog 门面`、`consumequeue.service`、`ack`、`offset`、`server.ha`；`offset` → `commitlog 门面`、`consumequeue.service`、`ack` |
| meta | `meta`(7) | Topic/Subscription/ConsumeOrder 的 store 侧实现 + 系统 topic/group 注册 | → `consumequeue.service`（`MetaBootstrap`、`DefaultTopicService` → `ConsumeQueueFacade`，start 期注入）；另有上行 → `server.bootstrap.StoreRegister` |
| offset | `offset`(1) | `OffsetBootstrap`：装配 QueueProgress/QueueOffsetManager/CheckpointManager/ConsumerOffsetService | common（模型全在 common 模块） |
| timer | `timer`(2) `service`(3) `wheel`(6) `rocksdb`(1) | 定时消息：策略选择 + 时间轮实现 | `service`↔`wheel`；`wheel`/`service` → `messagequeue.queue.MessageService` |
| retention | `retention`(1) `cleanup`(2) `cleanup/cleaner`(6) `compaction`(2) `transfer`(2) | 过期清理/压实/转存 | `cleanup` → `cleaner`；compaction/transfer 仅依赖 common 的 CommitHandler SPI |

### 类级关键边（源 → 目标：类，语义）

| 边 | 类级证据 | 语义 |
|---|---|---|
| messagequeue.queue → commitlog | `EnqueueService`、`MessageService` → `CommitLogFacade`（`DequeueService` 经 MessageService，不直接依赖） | 写入与按 offset 取消息 |
| messagequeue.queue → consumequeue.service | → `ConsumeQueueFacade` | 读索引、写前 `assignOffset` |
| messagequeue.queue → messagequeue.ack | `DequeueService`、`CheckpointService` → `AckService` 等 | 读路径维护 in-flight / pop checkpoint |
| messagequeue.ack → messagequeue.queue | `AckService`、`InvisibleService`、`AckBootstrap` → queue 包 | ack 推进偏移、重投不可见消息 |
| messagequeue.offset → commitlog/consumequeue.service/ack | `OffsetService`、`NextOffsetSetter` | 启动时校准各队列下一位 |
| messagequeue.queue → store.server.ha | `EnqueueService` → `CommitLogSynchronizer` | 从机读到的偏移缺数据时向主机补拉 |
| messagequeue → store.server.ha | `MQBootstrap` → `CommitLogSynchronizer` | `start()` 里把它注入 `EnqueueService` |
| meta → store.server.bootstrap | `MetaBootstrap`、`DefaultTopicService` → `StoreRegister` | `saveTopic` 后向注册中心宣告 topic；`start()` 里把 StoreRegister 注入 TopicService |
| meta → consumequeue.service | `MetaBootstrap`、`DefaultTopicService` → `ConsumeQueueFacade` | `start()` 里注入，建 topic 时创建队列 |
| dispatcher.dispatch → commitlog.file | `DispatchManager`/`CommitListener` → `CommitLogManager`、`FileCommitLog` | 按文件批量排空派发（绕过门面） |
| consumequeue.service ↔ consumequeue.file | Factory 创建 `FileConsumeQueue`；file 的 `Flusher/Loader/Recovery` → `ConsumeQueueRegistry` | 实现创建后经注册表被 flush/recover 找回 |
| timer.service ↔ timer.wheel | `TimerService` 策略创建 `DefaultTimer`；wheel → `CheckpointService` | 策略与实现互指 |
| timer.wheel / timer.service → messagequeue.queue | `DefaultTimer`/`TimerRecover`/`TimerService` → `MessageService` | 定时到期后经消息读写路径落地/取回 |
| consumequeue(根)/index(根) → dispatcher | `ConsumeQueueBootstrap:86`、`IndexBootstrap:57` → `CommitHandlerManager.register` | handler 注册接缝 |

## 三、门面与 SPI：两类接缝

**门面（Facade）**

- `CommitLogFacade`：insert / select(offset[,size]) / selectBuffer / existsOffset / getMin-Max-FlushedOffset，内部用 `OffsetCodec` 做 shard 全局偏移与分片内位置的换算（`CommitLogFacade.java`）。注释显示它历经 4 次改名，是全 store 被引用最多的 commitlog 入口。
- `ConsumeQueueFacade`：enqueue(CommitEvent) / get / assignOffset / increaseOffset / min-max offset，按 topic+queueId 经 `ConsumeQueueFactory` 分发到具体实现（File/Rocksdb/Cloud/Error，`ConsumeQueueFacade.java:25`）。

**派发 SPI（定义在 common 模块）**

- `CommitHandler.handle(CommitEvent)` 是所有下游（consumequeue/index/litetopic/compaction/transfer）的统一接口；`CommitHandlerManager` 是持有 handler 列表的广播器，兼带 dispatchedOffset 水位更新（`CommitHandlerManager.java:36-50`）。
- 下游子域的根包（Bootstrap + Handler 类）依赖 `dispatcher.CommitHandlerManager` 完成注册——**依赖方向是下游 → dispatcher**，dispatcher 自身不认识任何下游（只 import common 的接口）。

## 四、对 domain 之外的依赖

### 4.1 store.infra：文件栈 / 内存工具 / RocksDB

| 使用方 | infra 包与类 | 语义 |
|---|---|---|
| commitlog.file（2）、benchmark(2)、commitlog(1) | `infra.file.AllocateMappedFileService`、`DefaultMappedFileQueue` | mmap 文件分配与队列 |
| consumequeue.file(1)、index.file(1)、timer.wheel(1)、timer.service(1)、TimerLog | `infra.file.DefaultMappedFileQueue/DefaultMappedFile` | 各文件子系统共用同一套 mmap 栈 |
| commitlog.file(1) | `infra.memory.CLibrary` | mlock/madvise 等系统调用 |
| offset(经 common.foundation.kv)、store.infra 自身 | `infra.rocksdb.*`、`infra.cloud.OSS` | KV / 对象存储后端 |

### 4.2 store.server（三处向上依赖，4 个类）

- `messagequeue.queue.EnqueueService → server.ha.CommitLogSynchronizer`：从机读到的偏移缺数据时向主机补拉。
- 根包 `messagequeue`（`MQBootstrap`）→ `server.ha`：`start()` 里把 `CommitLogSynchronizer` 注入 `EnqueueService`。
- `meta`（`MetaBootstrap`、`DefaultTopicService`）→ `server.bootstrap.StoreRegister`：`saveTopic` 后向注册中心宣告 topic；`start()` 里把 `StoreRegister` 注入 TopicService。

三条边都是单向的，运行期经 start 期 setter 注入，由 `test/architecture` 的 `LayerDependencyTest.KNOWN_STORE_DOMAIN_TO_SERVER` 固化。

### 4.3 store.api：适配层与装配环

`store.api` 的 7 个 `*StoreImpl` 实现 common.server 定义的存储 SPI（`MQStore`/`TopicStore`/`SubscriptionStore`/`ConsumeOffsetStore`/`TimerStore`/`ConsumeOrderStore`/`CommitLogStore`），内部委托 domain 门面——**api → domain**。同时各 domain Bootstrap import api 实现类完成注册（`CommitLogBootstrap → CommitLogStoreImpl`、`OffsetBootstrap → ConsumeOffsetStoreImpl`（`OffsetBootstrap.java:70`）、`messagequeue → MQStoreImpl`）——**domain → api**。这是 broker 侧同款的组合根装配环。

### 4.4 common 模块：模型与水位

| 外部区域 | 最重的使用方（条数） | 典型内容 |
|---|---|---|
| `common.domain` | commitlog.file 41、messagequeue.ack 32、timer.wheel 16、dispatcher.dispatch 9 | `MessageBO`、`QueueUnit`、`CommitEvent/CommitHandler`、`QueueProgress`、`OffsetCodec`、ack/pop DTO |
| `common.foundation` | commitlog.file 21、timer.wheel 4 | mmap（`MappedFileQueue`/`InsertResult`）、锁（`CommitLogLock`/`CommitLogSpinLock`）、异常 |
| `common.config` | commitlog.file 10、timer.wheel 8、ack 6 | `StoreConfig`/`CommitConfig`/`TimerConfig`/`MessageConfig` |
| `common.server` | offset 3、messagequeue 1 | `StoreScheduler`、`StoreState`、存储 SPI |

注意：**offset 子域（QueueProgress、QueueOffsetManager、CheckpointManager）与派发 SPI 全部定义在 common 模块**，store.domain.offset 只剩 1 个装配类。水位（insert/flush/dispatched/queue offset）的真相源在 common，各子域直接 import——这是"模型下沉"风格的极端体现。

## 五、循环依赖清单

| # | 环 | 断点在哪 | 性质 |
|---|---|---|---|
| 1 | messagequeue.queue ↔ messagequeue.ack | `DequeueService`/`CheckpointService` 用 ack 包（in-flight、pop checkpoint）；`AckService`/`InvisibleService`/`AckBootstrap` 反向用 queue 包（推进偏移、重投） | 功能耦合最深的一对：ack 的语义就是"读路径的状态机"，拆分需先定义读状态归属 |
| 2 | consumequeue.service ↔ consumequeue.file | Factory 正向创建实现；`Flusher/Loader/Recovery` 经 `ConsumeQueueRegistry` 反向找实例 | 注册表模式，运行期无环调用，编译期包环 |
| 3 | timer.service ↔ timer.wheel | `TimerService` 按 TimerConfig 策略创建 `BlackHoleTimer`/`RocksdbTimer`/`DefaultTimer`；wheel 运行期回调 `CheckpointService` 存进度 | 策略模式常规代价 |
| 4 | commitlog.file 内部 | `CommitLogManager`/`FileCommitLog` ↔ `flush.manager` ↔ `flush.flusher`（flusher 构造注入 `FileCommitLog`，2026-12-12 重构后）+ `route` 子包 | 刷盘与写入共享文件对象，属存储内核的高内聚区 |
| 5 | store.api ↔ domain | 见 §4.3 | 组合根装配环，可接受 |

## 六、进行中的重构对依赖的影响（快照时点）

1. **dispatch 流水线**（已提交部分 + 未提交部分）：`DecodeResult/DecodeTask/DecodeService/DispatchService` 骨架已入库（`5d07c043b`、`a7874abef`、`afab80067`），`CommitListener`（原 CommitDispatcher）按文件批量排空 + 解码拆分为 per-index 工作项的改造进行中。`dispatch → commitlog.file` 的直连边属于该流水线的一部分。
2. **queue offset 持久化**（未提交）：common 侧 `QueueOffset` 快照类 + `QueueOffsetManager` 重写、`CheckpointService` 四方法删除，`OffsetBootstrap`/`ConsumeQueueRecovery`/`FileConsumeQueue` 随之改动；恢复侧的 `getQueueSnapshot + restoreFrom` 接线尚待完成。offset 子域的依赖面短期会继续变化。
3. **compaction/transfer 两个 handler 尚未接线**：`CompactionCommitHandler`/`TransferCommitHandler` 实现 `CommitHandler`，但工作区 main 源码内没有任何 `register` 调用点（对比 consumequeue/index 均已注册）。retention 的压实/转存当前不会收到派发事件。

## 七、观察与关注点

1. **domain → server 的上行依赖共 3 条边、4 个类**（§4.2）。server → domain 本来就有装配下行边（`ComponentRegister` 驱动各 Bootstrap），所以这几条上行边再多就会交织成 domain↔server 环；`CommitLogSynchronizer`、`StoreRegister` 若反向调用 domain 子服务即是开始，加新功能时值得守住这条线。
2. **commitlog 门面的唯一例外**是 dispatcher 直连 `CommitLogManager/FileCommitLog`。若未来 commitlog 增加 shard 之外的新实现（cloud），派发器需要同步适配——门面抽象在此处是显式让位的性能选择。
3. **benchmark 位于 main 源码树**（`commitlog/benchmark`，2 类，依赖 common.testing + infra.file），随生产制品编译发布；与 `performance` 测试模块的 JMH 基准是两套并存。
4. **meta/offset 子域是纯装配壳**（meta 7 类全是 common 接口的 store 侧实现，offset 1 类），它们的复杂度全部住在 common 模块；评估改动影响时应同时看 `common/domain/offset` 与 `common/server/store`。
5. **consumequeue.error 是特殊实现**：`ErrorConsumeQueue` 被门面用于承载坏消息（`consumequeue.service → error 1`），是 4 个实现中唯一有"业务语义"的实现，删消息/排查脏数据时会经过它。
