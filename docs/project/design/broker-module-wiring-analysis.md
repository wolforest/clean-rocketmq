# Broker 模块装配与 ApplicationContext 注册分析

- 分析对象：`broker/src/main/java/com/wolfmq/broker` 全模块（api / domain / infra / server 四层）
- 快照时点：2026-12-15（工作区快照，含未提交改动）
- 方法：全量扫描 `context.register(...)`（共 **40 处**，2026-12-18 复核更正，原记 39）及其所在方法/生命周期阶段；阅读 `Broker.java`、`ComponentRegister`、`ContextInitializer` 与各 Bootstrap 的驱动链
- 姊妹篇：[store-module-wiring-analysis.md](store-module-wiring-analysis.md)、[broker-domain-dependency-analysis.md](broker-domain-dependency-analysis.md)
- 守护：模块间与四层方向由 `test/architecture` 的 `ModuleDependencyTest`、`LayerDependencyTest` 固化（随默认构建执行）；注册清单由 `test/integration` 的 `BrokerWiringTest` 固化，broker→store 这条边由 `BrokerEmbeddedStoreRoundTripTest` 验证（均显式运行）
- 更正（2026-12-18，未提交改动）：domain/meta 子域已更名 **domain/route**，`MetaBootstrap`→**`RouteBootstrap`**（注册清单不变）；本文按改名前快照书写，表格里的 meta/MetaBootstrap 按新名对应

## 结论摘要

1. **所有注册只发生在两个阶段**：装配期（T0，`ContextInitializer` / `ComponentRegister` 执行时）与 initialize 期（T1，各 Bootstrap 的 `initialize()` 及其 `initXxx` 辅助方法）。**`start()` 里没有任何 `context.register`**（全模块 0 处）——start 只做启动动作（开 RPC 服务、起线程、连注册中心）。broker 侧没有 store 侧那种"start 期 setter 注入"，跨阶段依赖完全靠装配顺序保证。
2. 模块间依赖方向严格单向：**broker → common / rpc / registry / store**，后四者不反向依赖 broker。其中 broker→store 只有一条编译期边：`EmbedStoreBootstrap → com.wolfmq.store.Store`（内嵌模式时在 broker 进程里拉起完整 store，并把它 API 命名空间的 bean 批量 `registerAll` 倒入 broker 容器的**默认命名空间**，因为 `registerAll(Map)` 不带命名空间参数）。
3. 四层依赖呈"漏斗"：server → domain Bootstrap（5 个）→ 子服务 → infra 门面；api 只被 server 层调用（grpc/channel），自身依赖 domain 网关（类型引用）。
4. **ConsumeOrder 栈三层全部未接线**：`infra.store.ConsumeOrderStore` 门面、`EmbedConsumeOrderStore`、`RemoteConsumeOrderStore` 三个类都存在，但 StoreBootstrap/EmbedStoreBootstrap/RemoteStoreBootstrap 都不注册它们——消费顺序能力当前断在 broker 侧（store 侧已注册 `ConsumeOrderService`）。

## 一、模块间依赖全景

```mermaid
graph LR
    BR["broker"] -->|"EmbedStoreBootstrap→Store(1条)<br/>内嵌完整store"| ST["store"]
    BR -->|"NettyClient、MQFacade等6门面<br/>grpc 48条、rpc.processor"| RPC["rpc"]
    BR -->|"RouteLoader(2处)"| REG["registry"]
    BR -->|"DTO/Config/Scheduler"| COM["common"]
    ST --> COM2["common"]
    ST --> RPC2["rpc"]
    RPC -.-> REG2["registry"]
```

| 依赖边 | 条数 / 位置 | 说明 |
|---|---|---|
| broker.infra.embed → **store.Store** | 1（`EmbedStoreBootstrap.java:14`） | 全仓库唯一 broker→store 编译期依赖；`enableEmbedStore` 时 `new Store(argument)` + `store.initialize()` |
| broker.infra.embed → rpc | 6 | `EmbedMQStore` 等底层走 `rpc.store.facade.MQFacade` |
| broker.infra.remote → rpc | 18 | Remote 实现 + `RpcClient/MQClient` 直连远端 store |
| broker.infra.store → rpc | 6 | 6 个门面类自身都 import rpc facade（远程分支用） |
| broker.infra（BrokerRegister）/ server → rpc | 3 / 2 | `NettyClient`、registry 客户端 |
| broker.server.grpc → rpc | 48 | grpc 网关的协议依赖，全模块最重 |
| broker.domain.meta / server → registry | 3 / 2 | `RouteLoader`（nameserver 路由） |
| store / rpc / registry → broker | **0** | 无反向依赖 |

## 二、四层依赖（api / domain / infra / server）

```mermaid
graph TD
    subgraph server
        GRPC["server.grpc 26类"] --> API["api 4 Controller + validator"]
        CH["server.channel"] --> API
        CR["ComponentRegister"] --> BOOT
    end
    BOOT["domain 5 Bootstrap"] --> DOM["domain 子服务"]
    DOM --> IF["infra.store 6 门面"]
    DOM -.->|"revive/ack 等 9 处直连"| RPCF["rpc.store.facade"]
    IF --> EMB["infra.embed"]
    IF --> REM["infra.remote"]
    EMB --> RPCF
    REM --> RPCF
    EMB --> ST["store.Store（内嵌）"]
    CR --> INFRA["infra: BrokerRegister/Store/Task"]
```

| 边 | 条数 | 关键证据 |
|---|---|---|
| api → domain | 6 | Controller 的类型引用指向网关实现（`Consumer`/`Producer`/`Transaction`/`RouteService` 等）；依赖随实现走，属于接口-实现环的装配侧 |
| api → common | 33 | DTO/校验器 |
| server → domain | 5 | 只 import 5 个 Bootstrap |
| server → infra | 3 | `BrokerRegister`、`StoreBootstrap`、`TaskBootstrap` |
| server.grpc → api | 26 | grpc activity/service 调 Controller（channel 4 + grpc 22） |
| domain → infra.store | 28 | 见 domain 报告 §3.1 |
| infra.store → embed / remote | 12 / 12 | 门面持有双实现 |
| infra.embed → common.server | 15 | api SPI（`MQStore` 等 common 接口） |
| infra.task → task.strategy | 3 | 任务绑定策略 |

## 三、启动驱动链

`Broker.main → initialize()`：

1. `ContextInitializer.init(args, context)`：解析命令行 → 注册 `BrokerConfig`、`StoreArgument`、`EventBus`（T0）。
2. `ComponentRegister(context).register()` → `execute()`：按 **infra → domain → server** 顺序装配（T0 注册 + `manager.register`）：
   - **infra**：`NettyClient`（仅 context）→ `BrokerRegister`、`RouteLoader`（`registryAddress` 非空才注册；context + manager）→ `StoreBootstrap` → `TaskBootstrap`（仅 manager）
   - **domain**：`MetaBootstrap` → `TransactionBootstrap` → `ProducerBootstrap` → `TimerBootstrap` → `ConsumerBootstrap`（仅 manager）
   - **server**：`GrpcBootstrap` → `registerRpc()`（**空方法**）→ `ChannelBootstrap`（仅 manager）
3. `manager.initialize()`：按注册顺序逐个 `initialize()`。
4. `start()` → `manager.start()`；`shutdown()` → `manager.shutdown()`（**逆序**，LifecycleManager 语义）。

**manager 注册顺序 = 启动顺序**，这条序正是依赖能成立的根基：
`MetaBootstrap.initialize` 用到 `TopicStore/SubscriptionStore`（StoreBootstrap 先行）、`RouteLoader`（ComponentRegister 先行）与 `EmbedTopicStore`（EmbedStoreBootstrap 先行）；`GrpcBootstrap`/`ChannelBootstrap` 最后，拿到的 Controller 全部就绪。

## 四、ApplicationContext 注册清单（40 处）

图例：**键**=注册查找键（默认=对象自身类）；**纳管**=是否进 LifecycleManager；**条件**=注册的前提。

### T0 装配期（6 处）

| 对象 | 键 | 注册者 | 纳管 | 条件 |
|---|---|---|---|---|
| BrokerConfig | 默认 | ContextInitializer L32 | ✗ | |
| StoreArgument | 默认 | ContextInitializer L35 | ✗ | |
| EventBus | 默认 | ContextInitializer L42 | ✗ | |
| NettyClient | 默认 | ComponentRegister L82 | ✗ | |
| BrokerRegister | 默认 | ComponentRegister L93 | ✓ | `registryAddress` 非空 |
| RouteLoader | 默认 | ComponentRegister L98 | ✓ | 同上 |

### T1 initialize 期（34 处）

**infra.store.StoreBootstrap**（5 处，initServices 期间临时关闭 `throwOnNotFound`，因为 remote 服务可能不存在）：

| 对象 | 键 | 阶段方法 |
|---|---|---|
| MQStore 门面 | 默认 | initMQStore L72 |
| TopicStore 门面 | 默认 | initTopicStore L79 |
| ConsumeOffsetStore 门面 | 默认 | initConsumeOffsetStore L86 |
| SubscriptionStore 门面 | 默认 | initSubscriptionStore L93 |
| TimerStore 门面 | 默认 | initTimerStore L100 |

**infra.embed.EmbedStoreBootstrap**（7 处，条件 `enableEmbedStore`）：

| 对象 | 键 | 阶段方法 | 备注 |
|---|---|---|---|
| 内嵌 Store 的全部 API bean（6 个 SPI） | 默认（来源是 store 的 API 命名空间，`registerAll` 不带命名空间参数，落入 broker 的默认命名空间） | initStore L68 | 先 `store.initialize()` 再整批倒入 broker 容器；broker 的 Embed 实现从这里按默认键取 SPI |
| EmbedLoadBalance | 默认 | initLoadBalance L78 | 依赖上面倒入的 TopicStore/SubscriptionStore |
| EmbedMQStore / EmbedTopicStore / EmbedSubscriptionStore / EmbedConsumeOffsetStore / EmbedTimerStore | 默认 | initEmbedServices L84-100 | 持门面 + loadBalance |

**infra.remote.RemoteStoreBootstrap**（5 处）：RemoteMQStore/RemoteTopicStore/RemoteSubscriptionStore/RemoteConsumeOffsetStore/RemoteTimerStore，默认键，initServices L49-65。

**infra.task.TaskBootstrap**（1 处）：TaskLoader → 键 `TaskLoader.class`，initialize L25。

**domain.MetaBootstrap**（2 处）：RouteService（默认，L81）、RouteController（**API 命名空间**，L40）。

**domain.TransactionBootstrap**（2 处）：Transaction（initTransaction L121）、TransactionController（API，initController L126）。

**domain.ProducerBootstrap**（4 处）：ProducerManager（L32）、ProducerController（API，L36）、ProduceHookManager（initMessageSender L51）、QueueSelector（L55）。

**domain.ConsumerBootstrap**（8 处）：ConsumerManager（initTools L68）、ConsumeHookManager（L71）、ReceiptHandler 实现 → 键 `ReceiptHandler.class`（initReceiptHandler L63）、BrokerAckService（initAck，AckBootstrap L35）、InvisibleService（L40）、PopService（initPopService L74）、Consumer 网关（initConsumer L108）、ConsumerController（API，initController L113）。

**domain.TimerBootstrap**（0 处）：只创建 TimerHook 并挂入 ProduceHookManager，无注册。

**server 层**（0 处）：GrpcBootstrap/ChannelBootstrap 不向 context 注册任何对象。

### start() 期（0 处）

无任何注册；`EmbedStoreBootstrap.start()` 调 `store.start()`，其余 Bootstrap 的 start 起线程/定时器。

## 五、阶段划分规律

| 阶段 | 干什么 | broker 侧实例 |
|---|---|---|
| T0 装配期 | 零依赖根对象（配置、事件总线、RPC 客户端）+ 把 Bootstrap 挂进 manager | 6 处 |
| T1 initialize | 创建并注册全部业务服务；`getBean` 只能拿到**先于自己初始化**的对象 | 34 处 |
| T2 start | 启动动作（服务器、线程、连接），不注册 | 0 处 |
| shutdown | 逆序关闭 | — |

跨阶段依赖的处理：broker 侧**全部在 T1 前解决**（装配顺序），不存在 store 侧那种 start 期 `inject()` 补注——因为 broker 的 domain 在 infra 之后初始化，天然拿得到门面。

## 六、观察点

1. **ConsumeOrder 栈未接线**（本模块最重要的缺失）：`infra.store.ConsumeOrderStore` 门面从未被创建注册，`Embed/RemoteConsumeOrderStore` 同样无人注册；而 store 侧 `DefaultConsumeOrderService`（`ConsumeOrderService.class` 键）已在 MetaBootstrap 注册。消费顺序功能在 broker 入口处断裂。
2. **`registerRpc()` 是空方法**（`ComponentRegister.java:76-78`）：broker 的 rpc 服务端目前没有装配入口。
3. **API 命名空间的用途边界清晰**：只有 4 个 Controller（`BrokerWiringTest` 固化为精确集合）。内嵌 store 倒入的 6 个 SPI 落在默认命名空间，不进 API 命名空间。store 侧则把 `*StoreImpl` 同时注册在 API 命名空间（供 broker 取用）。
4. **条件注册三处**：BrokerRegister/RouteLoader（registryAddress）、Embed 系（enableEmbedStore）；`ContextInitializer` 无条件。`StoreBootstrap.initialize` 用完 `setThrowOnNotFound(false)` 会恢复原值。
5. **MetaBootstrap 是 domain 中唯一不 new Bootstrap 子装配器的**：它直接在 initialize 里建 RouteService/TopicService/SubscriptionService；其余子域都委托子 Bootstrap（Ack/Pop/Renew/Revive 等），且 **Revive 系服务不注册进 context**（只在 ReviveBootstrap 内部持有）。
