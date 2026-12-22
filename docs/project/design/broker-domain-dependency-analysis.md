# Broker 模块 domain 层依赖分析

- 分析对象：`broker/src/main/java/com/wolfmq/broker`（main 源码，77 个类 / 18 个包）
- 快照时点：2026-12-15（工作区快照，含未提交改动）
- 方法：静态扫描全部源文件的 `import` 语句，按包聚合；**计数 = 跨包 import 条数**，不含同包引用；第三方依赖（wolf convention/util、lombok、netty、grpc）不在统计范围
- 姊妹篇：[store-domain-dependency-analysis.md](store-domain-dependency-analysis.md)
- 守护：跨子域方向由 `test/architecture` 的 `SubDomainDependencyTest` 固化（棘轮式：新增违规、或修掉了已知违规清单里的项，都会失败）
- 更正（2026-12-18，未提交改动）：domain/meta 子域已更名 **domain/route**（`MetaBootstrap`→`RouteBootstrap`），本文的"meta"子域与相关类名按新名对应

## 结论摘要

1. domain 层五个子域（consumer / meta / producer / timer / transaction）之间依赖**很薄**：跨子域业务边只有 5 条——pop→meta（选队列）、producer→meta（路由）、producer→transaction（事务消息入口）、transaction→producer（装配回查用的 ProducerManager）、timer→producer（钩子注册）；另有 4 条 Bootstrap→Controller 装配边指向 api 层。
2. 每个子域都是同一个模板：`<X>Bootstrap`（Lifecycle，装配本子域并注册网关）+ 网关类（`Consumer`/`Producer`/`Transaction`，实现 api 层 Controller 接口，向内委托子服务）。`broker.server` 只认识 5 个 Bootstrap，api 层只认识网关类。
3. 持久化出口名义上收敛于 `infra.store` 的 6 个门面（MQStore/TopicStore/SubscriptionStore/ConsumeOffsetStore/TimerStore/ConsumeOrderStore，embed/remote 双模式），但存在**第二个出口**：consumer.ack / pop / renew / revive / producer / transaction.backup 以及网关 `Consumer` 直接 import `rpc.store.facade.*Facade`，绕过 infra.store 门面。
4. 三处子域间双向/成对关系：producer↔transaction（功能环，装配期打破）、timer→producer（单向钩子）、check→producer（单向回查）；timer 子域内部 service↔transit↔context 有一组小环。
5. api↔domain 是装配环：api Controller 接口被 domain 网关实现，domain Bootstrap 又 import api Controller 完成注册。属组合根模式，非设计缺陷。

## 一、分层与装配模式

```mermaid
graph TD
    SRV["broker.server<br/>ComponentRegister / Bootstrap"] --> BS["domain 五个子域的 Bootstrap<br/>ConsumerBootstrap / MetaBootstrap / ProducerBootstrap<br/>TimerBootstrap / TransactionBootstrap"]
    API["broker.api<br/>4 个 Controller 接口"] --> GW
    BS --> GW["网关类<br/>Consumer / Producer / Transaction<br/>+ meta 的 BrokerTopicService/RouteService/SubscriptionService"]
    GW --> SUB["子域内部服务<br/>pop / ack / renew / revive / service / check / transit ..."]
    SUB & GW --> IF["infra.store 6 门面"]
    IF --> EMB["infra.embed Embed*Store"]
    IF --> REM["infra.remote Remote*Store"]
    EMB & REM --> RPCF["rpc.store.facade.*Facade"]
    META["meta.RouteService"] --> RLL["rpc.registry.route.RouteLoader"]
```

装配规则（以 consumer 为例，其余同构）：

- `ConsumerBootstrap`（`domain/consumer`）依次 initialize/start/shutdown 本子域的 4 个子 Bootstrap（pop/ack/renew/revive），最后把网关 `Consumer` 注册为 `ConsumerController` 的实现（`ConsumerBootstrap.java:47`）。
- 网关 `Consumer` 持有 PopService / BrokerAckService / ConsumerManager / InvisibleService，`api.ConsumerController` 的调用全部落到它身上（`Consumer.java:24`）。
- `broker.server` 层只 import 5 个 Bootstrap（`broker.server -> broker.domain.{consumer,meta,producer,timer,transaction} 各 1`），不触碰子服务。

因此 domain 内部的依赖方向是：**server → Bootstrap → 网关 → 子服务**；api 层接口由 domain 实现，Controller 与网关之间是接口/实现关系。

## 二、domain 内部依赖明细

### 2.1 包清单

| 包 | 类数 | 职责 |
|---|---|---|
| `domain/consumer` | 2 | 网关 `Consumer` + `ConsumerBootstrap` |
| `domain/consumer/consumer` | 2 | `ConsumerManager`（客户端注册表）、`ConsumeHookManager`；consumer 子域的公共叶子 |
| `domain/consumer/pop` | 5 | POP 拉取主链路：`PopService`、`BrokerDequeueService`、`QueueSelector`、`ContextBuilder` |
| `domain/consumer/ack` | 4 | `BrokerAckService`、`InvisibleService`、`AckValidator` |
| `domain/consumer/renew` | 5 | 不可见消息续期：`RenewService`、`DefaultReceiptHandler`、两个 Listener |
| `domain/consumer/revive` | 8 | 死信/重试投递：`Reviver`、`RetryService`、`ReviveThread`、`ReviveOffsetService` |
| `domain/meta` | 6 | `RouteService`（从 nameserver 拉路由）、`BrokerTopicService`、`SubscriptionService`、`BrokerOffsetService`、`RouteMocker` |
| `domain/producer` | 6 | `Producer` 网关、`EnqueueService`、`QueueSelector`、`ProducerManager`、`ProduceHookManager` |
| `domain/timer` | 2 | `TimerHook`（生产钩子）、`TimerBootstrap` |
| `domain/timer/context` | 1 | `TimerContext` 聚合 |
| `domain/timer/service` | 5 | `CheckpointService`、`SplitService`、`TimerConverter`、`TimerFactory`、`WarmupService` |
| `domain/timer/transit` | 5 | 定时消息搬运：`TimerQueueConsumer`、`TimerTaskScheduler/Saver/Scanner`、`TimerMessageProducer` |
| `domain/transaction` | 2 | 网关 `Transaction` + `TransactionBootstrap` |
| `domain/transaction/service` | 9 | `PrepareService`、`CommitService`、`RollbackService`、`BatchCommitService`、`SubscribeService` 等 |
| `domain/transaction/check` + `check/context` + `check/service` | 2+2+4 | 事务回查：`TransactionChecker`、`CheckService`、`PrepareMessageChecker`、`DiscardService`、`OperationMessageLoader` |
| `domain/transaction/receipt` | 3 | `ReceiptRegistry`、`Receipt`、`ReceiptCleaner`（事务回执句柄） |
| `domain/transaction/backup` | 2 | 备用事务服务（rpc 直连） |
| `domain/transaction/monitor` | 2 | `TransactionMetrics` |

### 2.2 内部边（源 → 目标，import 条数）

| 源 | 目标 | 条数 | 类级证据与语义 |
|---|---|---|---|
| consumer.pop | consumer.consumer | 2 | `ContextBuilder`/`PopService` 用 `ConsumerManager` 查客户端订阅 |
| consumer.ack | consumer.consumer | 3 | ack 前校验消费组在线状态 |
| consumer.renew | consumer.ack | 2 | 续期即"重新 ack"，复用 `BrokerAckService` |
| consumer.renew | consumer.consumer | 2 | 同上，校验在线 |
| consumer.pop | meta.RouteService | 2 | `QueueSelector` 从路由选队列 |
| producer | meta.RouteService | 2 | `QueueSelector` 同上 |
| producer | transaction.Transaction | 2 | `EnqueueService`/`ProducerBootstrap`：事务消息 prepare 入口 |
| transaction.check | producer.ProducerManager | 1 | `CheckService` 找到生产者客户端做回查 |
| transaction(根) | producer.ProducerManager | 1 | `TransactionBootstrap` 装配时把 ProducerManager 交给 check 链路 |
| transaction.check | transaction.service | 5 | 回查半消息时读/改事务消息 |
| transaction.check | transaction.receipt | 2 | 回查前核对回执 |
| transaction.service | transaction.receipt | 2 | prepare 成功后登记回执 |
| transaction(网关) | receipt + service | 4+11 | `Transaction.submit` 按 `TransactionType` 分发 commit/rollback（`Transaction.java:47`） |
| timer.TimerHook/Bootstrap | producer.ProduceHookManager | 1+1 | 定时消息以生产钩子形式挂进发送链路 |
| timer.service | timer.transit | 1 | `TimerFactory` 组装 transit 组件 |
| timer.transit | timer.service | 3 | transit 运行期读写 checkpoint/拆分（`TimerTaskScanner` 等 3 类） |
| timer.context | timer.transit | 2 | `TimerContext` 聚合 transit 的 producer/scheduler |
| consumer(网关) | pop/ack/consumer | 各 1~5 | 网关委托 |

**叶子**：`consumer/consumer` 与 `transaction/receipt` 不依赖任何 domain 包，是各自子域的公共层；`meta` 不依赖其他子域（是 pop/producer 的共同上游）。

```mermaid
graph TD
    subgraph consumer 子域
        CG["Consumer 网关"] --> POP[pop]
        CG --> ACKP[ack]
        CG --> CM["consumer.consumer"]
        POP --> CM
        ACKP --> CM
        REN[renew] --> ACKP
        REN --> CM
    end
    subgraph producer / transaction / meta
        PROD[producer] --> META[meta.RouteService]
        PROD --> TRANS["transaction 网关"]
        CHK["transaction.check"] --> PM["producer.ProducerManager"]
        TRANS -.装配.-> PM
        CHK --> TSV["transaction.service"]
        TSV --> RCP["transaction.receipt"]
    end
    subgraph timer 子域
        THK["timer.TimerHook"] --> PHM["producer.ProduceHookManager"]
        TSVC["timer.service"] --> TTR["timer.transit"]
        TTR --> TSVC
        TCTX["timer.context"] --> TTR
    end
    POP --> META
```

## 三、对 domain 之外的依赖

### 3.1 infra.store：六个双模门面（主出口）

`broker/infra/store` 提供 6 个门面类，每个门面构造时同时注入 `Embed*Store` 与 `Remote*Store`，按 `BrokerConfig` 分流（`StoreBootstrap.java:68-101`）。`StoreBootstrap` 负责把两套实现都初始化并注册门面。

domain 各包对 infra.store 的使用面（import 条数）：timer.transit 5、transaction.service 5、revive 4、transaction 3、pop 3、meta 3、ack/renew/producer/TimerHook/TimerContext 各 2、consumer 网关 1。

依赖点集中在五个门面：`MQStore`（写读消息）、`TopicStore`、`SubscriptionStore`、`ConsumeOffsetStore`、`TimerStore`；`ConsumeOrderStore` 无 domain 直接引用。

注意：`infra.embed` 的 `EmbedMQStore` 底层同样 import `rpc.store.facade.MQFacade`，`infra.remote` 额外使用 `RpcClient/MQClient` 直连远端 store——即 embed/remote 的差别在连接方式，不在接口。

### 3.2 rpc 门面直连：第二个出口（9 处，绕过 infra.store）

| 使用方 | 直连的 rpc 类 | 条数 |
|---|---|---|
| consumer.revive | `MQFacade`(5) `ConsumeOffsetFacade`(4) `TopicFacade`(3) `SubscriptionFacade`(2) | 14 |
| producer（`ProducerManager`） | `rpc.broker.rpc.protocol.body.ProducerInfo/ProducerTableInfo`、`rpc.common.core.channel.ClientChannel` | 7 |
| consumer.ack | `MQFacade`(4) `TopicFacade`(2) | 6 |
| transaction.backup | rpc store facade | 2 |
| consumer.pop | rpc store facade | 4 |
| meta | `RouteLoader`(rpc.registry) + facade | 3 |
| consumer 网关（`Consumer.java:16`） | `SubscriptionFacade` | 1 |
| renew | rpc store facade | 1 |

语义：revive 投递重试/死信时按 revive topic 走完整的"读路由→读订阅→读消息→推进偏移"链路，直接使用底层 facade；`ProducerManager` 注册的是协议层对象，天然属于 rpc 侧。

### 3.3 common 模块与 rpc/registry：最大的依赖面

| 外部区域 | 最重的使用方（条数） | 典型内容 |
|---|---|---|
| `common.domain` | transaction.service 48、revive 42、timer.transit 30、pop 27、renew 23 | `MessageBO`、Pop/Ack/Invisible 的 Request/Result DTO、`ReceiptHandler`、`TimerEvent`、事务 DTO |
| `common.server` | consumer 15、transaction.service/timer.transit 各 6~9 | `RequestContext`、`ClientChannelInfo`、`TaskLoader`、`MessageQueueView` |
| `common.config` | consumer 20、transaction 20、timer.transit 8、check 8 | `BrokerConfig` + 业务配置（TimerConfig/TransactionConfig/TopicConfig） |
| `common.foundation` | consumer 14、producer 6 | 异常、错误码、事件、锁 |
| `rpc`（含 registry） | revive 14、producer 7、ack 6、pop 4、meta 3 | 见 3.2 |

模型（DTO/枚举/异常）整体下沉在 common 模块，domain 层基本不含自有 DTO——这是全仓库的统一风格，store 侧相同。

## 四、循环依赖清单

| # | 环 | 性质 |
|---|---|---|
| 1 | producer ↔ transaction | 功能环：生产侧 `EnqueueService` 调 `Transaction` 做 prepare；事务侧 `CheckService` 经 `ProducerManager` 回查客户端。运行期无相互调用死锁，但编译期包环。 |
| 2 | timer.service ↔ timer.transit（+context→transit） | 子域内小环：`TimerFactory` 组装 transit；transit 运行期反向用 service 的 checkpoint/拆分。可经 context 聚合打破，代价小。 |
| 3 | api ↔ domain | 装配环：Controller 接口在 api、实现在 domain，Bootstrap import Controller 注册实现。组合根模式，可接受。 |
| 4 | timer → producer | 单向钩子（`TimerHook` → `ProduceHookManager`），非环，列出以对照 #1。 |

## 五、观察与关注点

1. **依赖出口不一致**：持久化有 infra.store 门面与 rpc facade 直连两个出口。revive/ack/pop/网关 `Consumer` 的直连使"embed/remote 双模切换"对它们不生效（直连分支只走 rpc 语义），排障时需要区分两条路径。
2. **网关过薄风险低**：网关类基本是纯委托（`Consumer`、`Transaction` 均无业务逻辑），子域间语义耦合集中在 check→producer 与 renew→ack 两条边上，边界清晰。
3. **meta 是公共上游**：pop 与 producer 都只依赖 `RouteService` 一个类；若未来订阅/主题服务也需要被跨域使用，建议沿用"只引 RouteService 级别的窄类"的现状。
4. **transaction.backup 命名下的类是 `TransactionService`**（`backup/TransactionService.java`），与 `service/` 子包的 9 个服务类同名空间易混淆；它依赖 rpc 门面，是备用远端实现。
5. **common.server.TaskLoader**：timer 子域通过 `common.server.task.TaskLoader` 参与统一任务调度，domain 对 server 公共调度设施有单向依赖（timer 1 条、无反向）。
