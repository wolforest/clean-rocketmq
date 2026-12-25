# WolfMQ 框架设计

> RocketMQ 核心不足 5 万行，在其肩上提升性能、扩展功能，并不困难。<br />
> 真正的挑战在于: **如何持续保持代码的简洁与可维护?** —— 框架设计要回答的，就是这个问题。

本系列梳理 WolfMQ（对外名 Clean-RocketMQ）的框架设计：框架是什么、由什么组成、怎么落地。
写作顺序与每篇要点见下方的文章地图。

## 系列思路

### 一条线：读懂 → 重构 → 沉淀 → 重写

* rocketmq-comment：官方分支 + 纯注释，用来读懂 RocketMQ。
* rocketmq-wolf：在 RocketMQ 5.2.x 上重构，整理出 api / infra / domain / server 四层。
* wolf：把可复用的部分沉淀成微框架（生命周期、容器、并发原语、Buffer、utils）。
* wolfmq：在框架之上从零重写，store 模块的四层与 rocketmq-wolf 近乎一一对应。

### 四幕 + 横切

* 第一幕 为什么需要框架：框架的定义与要素、重构与重写的分界、全景。
* 第二幕 通用框架：wolf 提供了什么。
* 第三幕 MQ 框架：WolfMQ 怎么落地（领域层抽象、代码规则约束、测试支撑、RPC 抽象）。
* 第四幕 三个视角：wolf（底座）、wolfmq（结构）、rocketmq（上游）各自怎么看框架。
* 横切：扩展性、配置、可观测性、性能体系、注册中心与主从。

### 边界

* 本系列写"框架支撑体系"。CommitLog 分片、刷盘、恢复这类存储内核机制不属于框架，只在《存储的接缝》里以契约层面带过，其余列入延伸候选池。
* 文章喂书：正文对应 `docs/book/rocketmq-framework.md`，候选池对应 `docs/book/rocketmq-storage.md`。
* 分析维度沿用 `docs/book/rocketmq-analyze.md` 十维架构分析里与框架相关的几维：模块结构、逻辑分层、领域模型、网络模型、线程模型、扩展性。

## 写作约定

* 读者：对 MQ、存储引擎设计感兴趣的外部读者。讲约束、方案与取舍，面向使用者的话题不写。
* 主语：WolfMQ。RocketMQ 用来对照取舍，wolf 只在用到时作为底座带出。容器化三篇例外：Spring、RocketMQ、WolfMQ 各以主角为主语，其余两个作对照。
* 基线：以已提交代码为准（本文数字核对于 afab80067，2026-12-15）。未提交标「进行中」，未落地标「规划中」；动笔前按当时的 HEAD 复核。
* 形式：一文件一篇，英文 kebab-case 文件名、不带序号，顺序以本文目录为准，中文标题。
* 写法：一篇一个观点，三个支撑（What / Why / How），一处 RocketMQ 对照；能用数据就不用形容词。
* 配图：放 `docs/article/img/framework/`，沿用 `<img src="/docs/article/img/..." />` 的写法；fireworks 的 JSON 源与 SVG 同目录，改图从 JSON 改再重渲染（容器标签用全中文，英文会被样式大写化；箭头标签避开小于 60px 的行距）。
* 单篇流程：先用 `writing-fragments` 攒素材，再用 `writing-shape` 成文。
* 名称：正文用 WolfMQ，首次出现时注明对外名 Clean-RocketMQ；代码标识符保持原样。

路径写法：WolfMQ 的 Java 路径省略 `src/main/java/com/wolfmq/` 前缀，例如 `store/Store.java` 指 `store/src/main/java/com/wolfmq/store/Store.java`；wolf 的路径省略 `common/src/main/java/cn/coderule/common/` 前缀。

对照源码：

* WolfMQ：本仓库。
* wolf：[wolforest/wolf](https://github.com/wolforest/wolf)，版本 0.1.1，本机 `~/code/github/wolf`（仓库内有软链 `.wolf`）。
* rocketmq-wolf：[wolforest/rocketmq-wolf](https://github.com/wolforest/rocketmq-wolf)，基于 RocketMQ 5.2.1-SNAPSHOT，本机 `~/code/github/rocketmq-wolf`。
* rocketmq-comment：[wolforest/rocketmq-comment](https://github.com/wolforest/rocketmq-comment)，本机 `~/code/github/rocketmq-comment`（`~/code/github/rocketmq` 是它的软链；仓库内有软链 `.refs/rocketmq`）。

## 文章地图

状态：已落地 / 部分落地 / 进行中 / 规划中。

### 第一幕 为什么需要框架

- [x] **1. 消息队列的"框架"指什么** `what-is-framework.md` ｜ 已落地
  * 观点：框架是业务代码之下、让它保持简洁可维护的那一层。对一个消息队列来说，框架不只是通用库，还包括领域层抽象、约定与测试支撑。
  * 三个项目一条线：读懂 → 重构 → 沉淀 → 重写。
  * 框架要素：版本与依赖管理、utils、领域层抽象（领域对象 / DTO / VO / 异常约定 / 锁 / 服务接口）、代码规则约束（命名、分层）、测试支撑、RPC 抽象。
  * RocketMQ 对照：上游的框架散落在巨类和工具包里，BrokerController 一个对象 3000 行、125 个依赖对象。
  * 素材：`../../../.wolf/common/src/main/java/cn/coderule/common/arch/sm/demo/README.md`、`docs/book/rocketmq-framework.md`、`docs/article/rocketmq/why-rewrite-rocketmq.md`、rocketmq-wolf 的 `../../../.wolf/common/src/main/java/cn/coderule/common/arch/sm/demo/README.md`。

- [x] **2. 重构 RocketMQ，重写 WolfMQ** `refactor-vs-rewrite.md` ｜ 已落地
  * 观点：重构解决"可读"，重写才解决"结构"。
  * 重构做到的（rocketmq-wolf）：约 10W+ 行可读性优化；拆 3000 行的 BrokerController 和 500 行的方法；改名用 `@renamed` 留痕；画 200+ 张图；3 人 8 个月；生产支撑 500 万+ 订单/天。
  * 重构动不了的：要保留 `org.apache.rocketmq` 的包名和协议，依赖方向、磁盘格式、偏移模型都碰不到。
  * 重写才有的（wolfmq）：模块依赖重新定向、CommitLog 分片与偏移编码、以 wolf 为底座。
  * 代价：测试与生态要重建，目前 gRPC 与移植的 remoting 并存。
  * 素材：两个项目的 `../../../.wolf/common/src/main/java/cn/coderule/common/arch/sm/demo/README.md`、`docs/article/rocketmq/clean-rocketmq.md`、`docs/project/plan.md`。

- [x] **3. WolfMQ 框架全景** `framework-overview.md` ｜ 已落地
  * 观点：一个微框架、一个共享内核、三个节点。
  * 分层：wolf（底座）→ common（共享内核：config / domain / foundation / monitor / server）→ rpc（网络层）→ registry 与 store（平级节点）→ broker → distribution；test、learn 是支撑模块。
  * 依赖方向只指向 common 与 rpc，节点之间互不依赖，只有 broker 依赖 store（为内嵌部署）。
  * 三个节点同一套装配模式：`Lifecycle` + `ComponentRegister`。
  * 一条消息的路径，只讲到模块级：gRPC 进 broker → store 写 CommitLog → 分发到 ConsumeQueue 与 Index → 消费。
  * 版本号不写在模块 pom 里，由 wolf-boot-parent 的 BOM 链统一管。
  * 素材：根 `pom.xml` 与各模块 `pom.xml`、`docs/article/architecture/logical.md`。

### 第二幕 通用框架：wolf 提供了什么

- [x] **4. 生命周期与组件装配** `lifecycle-and-assembly.md` ｜ 已落地
  * 观点：框架的第一要素是生命周期约定。谁先启动、谁后关闭，由注册顺序决定，而不是靠人记。
  * wolf 的 `Lifecycle`：initialize / start / cleanup / shutdown，加 7 个状态；`LifecycleManager` 按注册顺序初始化启动、逆序清理关闭。wolfmq 主代码有 75 个类实现 `Lifecycle`。
  * 装配即注册：Store、Broker、Registry 各有一份 `ComponentRegister`。Store 的注册顺序就是层次顺序：lib（EventBus）→ infra（NettyClient、StoreScheduler、AllocateMappedFileService、TransientPool、StoreRegister）→ domain（Offset、Meta、CommitLog、Dispatcher、ConsumeQueue、Index、MQ、Timer）→ server（Rpc、HA）。
  * 启停状态显式化：`StartupLock`（进程锁）加 `ShutdownLock`（abort 文件）推导出 `StoreState.shutdownSuccessfully`，`setServing` 决定是否对外服务。
  * RocketMQ 对照：上游的 `BrokerController` 里，启动顺序在 initialize 系列方法里手工编排；`shutdownBasicService()` 有 281 行、55 次 `.shutdown()` 调用，顺序靠人维护。
  * 待讨论：`LifecycleManager` 在关闭途中遇到异常会直接抛出，排在后面的组件不再关闭。
  * 素材：wolf `convention/service/Lifecycle.java`、`convention/service/LifecycleManager.java`；`store/Store.java`、`store/server/bootstrap/ComponentRegister.java`、`broker/server/ComponentRegister.java`、`broker/Broker.java`、`registry/Registry.java`、`common/foundation/lock/server/`。

- [x] **5. ServiceThread 与并发原语** `concurrency-primitives.md` ｜ 已落地，基准进行中
  * 观点：MQ 的后台线程几乎都是"可唤醒的循环"。把循环做成基类，业务线程只剩循环体。
  * wolf 提供 `ServiceThread`、`WakeupCoordinator`、`ThreadPoolFactory`、`DefaultThreadFactory`、`LockMap`、`SelectableBlockingQueue` 等。
  * wolfmq 主代码有 32 个 `ServiceThread` 子类：刷盘线程、每个分片一个的分发线程 `CommitListener`、`FlushWatcher`、`AllocateMappedFileService` 等。
  * 锁是领域设施，放在 common：`CommitLogLock`（Reentrant 与 Spin 可换）、`EnqueueLock`（按 topic@queue 加锁）、`DequeueLock`。
  * 用数据选型：spin 与 reentrant、atomic 与 adder 的结论来自 `test/performance` 的 JMH 基准。11 个基准里只有 `CounterMapBenchmark` 已提交，其余在工作区。
  * RocketMQ 对照：`ServiceThread` 同源，rocketmq-wolf 的包 `org.apache.rocketmq.common.lang.thread` 演变成 wolf 的 `cn.coderule.common.concurrent.thread`，唤醒逻辑拆成了独立的 `WakeupCoordinator`。
  * 素材：wolf `lang/concurrent/`；`common/foundation/lock/`；`test/performance/src/main/java/com/wolfmq/test/performance/concurrency/`。

- [x] **6. 工具层、Buffer 与依赖管理** `utils-buffer-and-deps.md` ｜ 已落地，Buffer 迁移未开始
  * 观点：工具层是框架里最容易膨胀的部分。做法是"能力接口 + 正交的小工具类"，并让消费方只依赖一个 common。
  * 能力接口 `convention/ability`（`Flushable`、`Recyclable`、`Retryable` 等）；工具类按 lang / io / net / encrypt / hash 分包。
  * 使用面：wolfmq 主代码五个模块有 263 个文件引用 wolf common，其中 util 155 个、convention.service 95 个、并发包 59 个、容器（`ApplicationContext`、`EventBus`）41 个。
  * Buffer 是一个诚实的案例：wolf 的 `Buffer` 与 `BufferPool` 有堆内、直接内存、MemorySegment、ByteBuf 四种实现，但 wolfmq 已提交代码里一处都没用；store 实际用的是 netty `ByteBuf`、裸 `ByteBuffer` 和自家的 `TransientPool`。抽象先行，迁移未开始。
  * 版本控制：继承 wolf-boot-parent（就是 wolf 的 `boot/` 模块），由它下面的 9 个 BOM 模块统一版本，wolfmq 的模块 pom 不写版本号。
  * 素材：wolf `convention/ability/`、`util/`、`lang/io/buffer/`、`boot/`；根 `pom.xml`、`common/pom.xml`、`rpc/pom.xml`。

### 第三幕 MQ 框架：WolfMQ 怎么落地

- [x] **7. 模块结构与分层** `layering.md` ｜ 已落地
  * 观点：分层靠依赖方向守住，而不是靠架构图。
  * 四层四职责：api 放对外契约与实现，infra 放没有业务语义的基础设施，domain 放领域逻辑，server 放运维装配（配置、线程、HA、RPC）。broker 同样是这四层，registry 是 domain / processor / server。
  * 血缘：上游的 store 根包平铺着几十个类，契约、实现、DTO 混在一起；rocketmq-wolf 先在 RocketMQ 5.2.x 的 store 与 broker 上落四层；wolfmq 的 store 沿用同一套包名，区别是把契约上提到 common，`store/api` 只放 `*Impl`。
  * 实测（HEAD 上 store 模块的 import）：infra 不依赖任何上层，0 处；domain 只在文件型实现和装配类里用到 infra，9 个文件；domain → server 还有 4 处反向引用，分别是 `MetaBootstrap`、`DefaultTopicService` 引用 `StoreRegister`，`EnqueueService`、`MQBootstrap` 引用 `CommitLogSynchronizer`。
  * 模块依赖：registry 与 store 平级，只有 broker 依赖 store。
  * 素材：`store/api/`、`store/domain/`、`store/infra/`、`store/server/`；rocketmq-wolf 的 `store/src/main/java/org/apache/rocketmq/store/`；`docs/book/rocketmq-analyze.md` 的 1.2.3、1.2.4。

- [x] **8. 领域层抽象** `domain-abstraction.md` ｜ 已落地
  * 观点：领域层的价值是把 MQ 概念变成代码里的通用语言。接口定义在 common，实现放进 store 与 broker，测试只依赖契约。
  * 领域对象：`Message` / `MessageBO` / `MessagePO`、`QueueUnit`、`CommitEvent`。
  * DTO 与状态：Enqueue* / Dequeue*、`InsertResult` / `InsertStatus`。
  * 异常约定：`InsertStatus` 映射成 `EnqueueException`（END_OF_FILE、MESSAGE_ILLEGAL）；wolf 侧分 `BusinessException`、`SystemException`、`StartupException`。
  * 服务接口三层：`common/server/store/api/` 的 `*Store` → `store/api/` 的 `*Impl` → `broker/infra/store/` 的 `*Store`。broker 侧每个接口有 Embed 与 Remote 两套实现，存算分离在这里落地。
  * RocketMQ 对照：上游把 `MessageStore`、`DefaultMessageStore` 和各种 Result / Status 平铺在同一个根包里；rocketmq-wolf 才把契约、DTO 与插件钩子收进 api 包。
  * 素材：`common/domain/`、`common/server/store/api/`、`store/api/`、`broker/infra/`。

- [x] **9. 存储的接缝** `storage-contracts.md` ｜ 已落地，部分实现进行中
  * 观点：存储内核不是框架，但存储的接缝是。写入、刷盘、分发、索引各有契约，实现才能替换，测试才能注入。
  * 四个契约：`CommitLog`（insert / select）；`MappedFile`（write / commit / flush 三个水位，加 8 字节文件尾标记）；`FlushManager`（SYNC 用 `GroupFlusher`，ASYNC 用 `IntervalFlusher`，测试和基准可以注入自己的刷盘策略）；`CommitHandler`（分发扩展点，现有 ConsumeQueue、Index、Filter、Compaction、Transfer 五个处理器）。
  * 四类可插拔后端：ConsumeQueue（file / rocksdb / cloud / error）、Checkpoint（file / mmap / rocksdb / memory）、Index（file / rocksdb / memory / cloud）、Timer（wheel / rocksdb / blackhole）。
  * 现状：`ConsumeQueueFactory` 固定返回 `FileConsumeQueue`；`DecodeService` 与 `DispatchService` 是已提交的空壳。接口先行的收益在测试，成本是实现还没跟上。
  * 本篇只讲契约，机制留给存储专题，见延伸候选池。
  * 素材：`common/foundation/mmap/`、`common/domain/commitlog/`、`store/domain/commitlog/file/flush/manager/`、`store/domain/dispatcher/`、`store/domain/consumequeue/service/ConsumeQueueFactory.java`。

- [x] **10. 命名约定与分层约定** `naming-and-rules.md` ｜ 约定已落地，守护规划中
  * 观点：约定要靠机制，而不是靠自觉。改名留痕、固定后缀、包名即层次。
  * 改名留痕：`@renamed from X to Y`，wolfmq 主代码 42 处，rocketmq-wolf 有 42 个文件。案例：ConsumeQueueGateway → Manager → Proxy → Facade；`PutMessageLock` → `CommitLogLock`；`MixAll` → `MQConstants`。
  * 后缀词表（HEAD 主代码文件计数）：Bootstrap 35、Facade 10、Handler 18、Lock 9。Bootstrap 负责装配，Facade 是门面，Handler 是分发处理器。
  * 分层约定目前只写在包名里：`test/architecture` 模块还没有测试源码，约定没有变成测试。
  * RocketMQ 对照：上游没有留痕的习惯，rocketmq-wolf 用自定义的 `@renamed` 注解补上。
  * 素材：全局搜索 `@renamed from`；`test/architecture/`；`docs/book/rocketmq-refactor.md` 的 2.1。

- [x] **11. 测试支撑** `test-support.md` ｜ 已落地
  * 观点：可测试性是框架设计出来的结果，不是事后补出来的。
  * 契约在 common，测试只依赖契约。`common/testing/` 提供 `MessageMock`、`QueueMock`、`ConfigMock`、`ConsumeQueueMock` 等 6 个 Mock。
  * 可注入的接缝：`FlushManager` 可替换，Checkpoint 有 Memory 实现，测试不用落盘。
  * 测试分模块：test 下有 api、integration、e2e、performance、quality、stability、architecture 七个子模块，其中 stability 与 architecture 还没有测试源码。
  * learn 模块：hello、minikv、minimq、miniregistry、minirpc、raftkv 六个迷你实现，既是教学副本，也是框架的最小用例。
  * 素材：`common/testing/`、`test/pom.xml`、`learn/pom.xml`、各模块的 `Base*IntegrationTest`。

- [x] **12. RPC 抽象** `rpc-abstraction.md` ｜ 部分落地
  * 观点：把网络层收进一个 rpc 模块，三个节点只是不同的处理器集合。
  * rpc 收编了 Netty 编解码、连接管理、空闲检测、线程池与信号量，以及三个扩展点：`RpcProcessor`、`RpcHook`、`RpcListener`。
  * 两套协议栈并存：移植的 RocketMQ remoting（`RocketMQSerializable` 线协议），和 gRPC（RocketMQ v2 protobuf，经 `wolf-grpc-starter`）。
  * 谁用哪套：Registry 与 Store 走自有 RPC；Broker 的前端是 gRPC，拦截器链是 GlobalException → Context → Header。
  * 现状：Broker 的 netty 版 `BrokerServer` 与 `RpcBootstrap` 是空壳。
  * RocketMQ 对照：remoting 是独立模块，但业务侧的 processor 与 controller 耦合在 broker 里。
  * 素材：`rpc/src/main/java/com/wolfmq/rpc/common/rpc/`、`broker/server/grpc/`、`store/server/rpc/`、`registry/`。

### 第四幕 三个视角

- [x] **13. wolf 的视角：底座** `perspective-wolf.md` ｜ 已落地
  * 观点：框架库的纪律是"只放每个项目都需要的"。生命周期、容器、并发原语、utils 进 wolf；MQ 语义一件不带。
  * wolf 模块地图：common（工具箱）+ boot（BOM）+ framework / mqclient / wolfid / httpclient（应用层积木）+ starters。
  * 使用面数据：wolfmq 主代码 263 个文件引用 wolf common；Buffer 四实现而迁移未开始——抽象的代价与时机。
  * 素材：wolf 仓库 `~/code/github/wolf`；第 4、5、6 篇。

- [x] **14. wolfmq 的视角：结构自由度** `perspective-wolfmq.md` ｜ 已落地
  * 观点：重写项目的框架问题不是"要不要框架"，是"框架给了多少结构自由度"。
  * 三节点同一装配、契约先行（common/server/store/api）、Embed / Remote 双形态、命名留痕、可注入接缝。
  * 代价：测试与生态重建、协议栈过渡态。
  * 素材：第 3、4、8、11 篇。

- [x] **15. rocketmq 的视角：隐式的框架** `perspective-rocketmq.md` ｜ 已落地
  * 观点：上游没有框架这个词，但框架的件都在——只是没有形状。
  * 巨类与平铺：BrokerController 3000 行、store 根包 46 个类、MixAll。
  * 值得带走的原语：ServiceThread、TransientStorePool、plugin / hook 机制——它们活在了 wolf 与 wolfmq 里。
  * 素材：rocketmq-comment 29802331a；第 1、2 篇。

### 横切（可选，按写作进度取舍）

- [x] **16. 扩展性：接缝在哪里** `extensibility.md` ｜ 部分落地
  * 观点：扩展性等于接缝的数量乘以接缝的清晰度。
  * 接缝清单：`CommitHandler`、`FlushManager`、四类可插拔后端、`CommitLogLock`、四种 `Exchange`（Direct / Fanout / Header / Topic）、三种 Tracer 实现（noop / open / wolf）、`RpcHook`、Embed 与 Remote。
  * RocketMQ 对照：存储实现由 `MessageStoreFactory.build` 按配置选一种，插件靠 `AbstractPluginMessageStore` 包装。
  * 素材：`store/domain/consumequeue/service/ConsumeQueueFactory.java`、`common/domain/exchange/`、`common/monitor/trace/`。

- [x] **17. 配置体系** `config-system.md` ｜ 已落地
  * 观点：配置按领域聚合，而不是平铺成几百个字段。
  * 三份 yml：`store.yml`、`broker.yml`、`registry.yml`，加载靠 wolf 的 `YamlUtil` 加命令行参数。
  * `StoreConfig` 聚合 Commit、ConsumeQueue、Index、Meta、Retention、KV、Checkpoint 配置和 `StorePath`。
  * 角色与环境显式建模：Master / Slave，Develop / Production。
  * RocketMQ 对照：平铺的 `BrokerConfig` 与 `MessageStoreConfig`。
  * 素材：`common/config/`、`distribution/conf/`。

- [x] **18. 可观测性挂钩** `observability-hooks.md` ｜ 部分落地
  * 观点：框架内建埋点接口，默认 Noop 实现，业务代码接入零成本。
  * `common/monitor/` 六件套：trace、metrics、telemetry、alert、logs、context。
  * Tracer 有 noop、open、wolf 三种实现。
  * 现状：各件的成熟度不一，动笔前逐个核对。
  * 素材：`common/monitor/`。

- [x] **19. 性能进化体系** `performance-evolution.md` ｜ 进行中
  * 观点：性能是设计出来的，也是量出来的。每个选型背后有一个基准。
  * 三层基准：performance 模块的 JMH 基准，store 内的 `InsertBenchmark` 与 `CommitLogManagerBenchmark`，e2e 的负载工具。
  * 每份基准配一份 .md 归档，数据带着测试条件一起留。
  * 现状：11 个 JMH 基准里只有 `CounterMapBenchmark` 已提交，其余 10 个在工作区；代表数据等基准提交后再引用。
  * 素材：`test/performance/`、`store/domain/commitlog/benchmark/`。

- [x] **20. 注册中心与主从** `registry-and-ha.md` ｜ 部分落地
  * 观点：注册中心无状态、组件化；Store 是注册的主体。
  * registry 无状态，与 Store、Broker 用同一套装配模式；路由表 `Route`，心跳超时扫描，异步注销。
  * 注册主体是 Store：`StoreRegister` 带着 `StoreInfo`（地址、HA 地址、超时、Topic 表）注册，并回填 master 与 HA 地址。Broker 侧 `BrokerRegister.register()` 没有调用点。
  * HA 原型已提交：主从同步，`CommitLogSynchronizer` 是同步点。根 README 的进度写的是"已部分完成"。
  * RocketMQ 对照：Broker 向 NameServer 注册。
  * 素材：`registry/`、`store/server/bootstrap/StoreRegister.java`、`broker/infra/BrokerRegister.java`、`store/server/ha/`。

- [x] **21. 容器化（上）：Spring 容器——一条流水线，三级扩展点** `spring-container.md` ｜ 已落地
  * 观点：Spring 把容器化四层做齐，靠的是一条固定的装配流水线（`refresh()`）和每一站上的扩展点；代价几乎都付在装配期，唯一每次调用付费的是代理。
  * 足迹：上游与 WolfMQ 的主代码都是零 Spring；wolf 主代码 30 个文件用 Spring 做配置类装配（`@Configuration` 13、`@Bean` 6），与手写的 `ApplicationContext` 并存。
  * 流水线：`refresh()` 12 步，前半段改定义、后半段造实例；单例在 `preInstantiateSingletons` 一次造完；关闭 `doClose()` 四步。
  * 三级扩展点：元数据级 `BeanFactoryPostProcessor` / 实例级 `BeanPostProcessor` / 容器级 `Lifecycle`、事件、`Scope`；AOP 是"初始化后处理"那一站的 `BeanPostProcessor`。
  * 生命周期与解耦：`DefaultLifecycleProcessor` 按 phase 分组、降序停、每组超时默认 10 秒；注入式依赖；三级缓存解循环依赖（Boot 默认关闭）。
  * RocketMQ 对照：Spring / RocketMQ / WolfMQ 三列表；能带走三样（分组逆序加超时、装配提成数据、事件错误处理），带不走一样（`BeanDefinition` 与 AOP）。
  * 素材：Spring Framework 7.0.11 源码（`AbstractApplicationContext`、`AbstractAutowireCapableBeanFactory`、`DefaultLifecycleProcessor`）；wolf 根 `pom.xml`；数字核对于 2026-12-19（wolfmq 854d7c25e）。

- [x] **22. 容器化（中）：RocketMQ——手写的容器** `containerization-rocketmq.md` ｜ 已落地
  * 观点：上游主代码零 Spring 依赖，登记、装配、生命周期由 2997 行的 `BrokerController` 手工完成；抽象只放在装配期（proxy 双模），不放在消息路径。
  * 容器化四层：登记查找 / 生命周期策略 / 装配 / 作用域代理切面；Spring 四层全占，上游停在"手写的容器"。
  * 依赖解耦：proxy 的 `ProxyStartAndShutdown` 统一启停链 + `ServiceManager` 接口双模（`ClusterServiceManager` 远程 4 工厂 / `LocalServiceManager` 内嵌 broker）。
  * 性能平衡：热路径零抽象（字段直引），抽象只在启动期；代价是 281 行 shutdown、24/25 处理器耦合、顺序靠人记。
  * 素材：rocketmq-comment 29802331a 的 `broker/BrokerController.java`、`proxy/ProxyStartup.java`、`proxy/processor/DefaultMessagingProcessor.java`、`proxy/service/`；数字核对于 2026-12-18。

- [x] **23. 容器化（下）：WolfMQ——容器做薄，装配做实** `containerization-wolfmq.md` ｜ 已落地，守护进行中
  * 观点：容器压成两个不到 200 行的类（登记查找 + 顺序启停），装配是 `ComponentRegister` 里的显式代码；查找式装配的代价用位置纪律守。
  * 薄容器：`ApplicationContext` 140 行（含命名空间）、`LifecycleManager` 56 行；生命周期三层：节点 → Bootstrap → 域内 Manager。
  * 契约命名空间：6 个 `*Store` 契约类型进 API 命名空间，监控走 MONITOR。
  * 查找边界：getBean 64 处、63 处在 Bootstrap（唯一例外 `Store.java`）；Supplier 延迟查找全仓 1 处；热路径字段直引。
  * RocketMQ 对照：热路径相同，差别在装配期集中与否——上游散在编排者里，wolfmq 分散到每层装配代码。
  * 素材：wolf 0.1.1 的 `convention/container/ApplicationContext.java`、`convention/service/LifecycleManager.java`；`store/server/bootstrap/ComponentRegister.java`、`store/domain/commitlog/CommitLogBootstrap.java`；数字核对于 2026-12-18（wolfmq 4067fba40）。

### 延伸候选池（存储内核，留给存储专题）

一行一个，只记切入点。想升成正篇，从这里挪进上面对应的幕即可。

* CommitLog 分片与偏移编码：`OffsetCodec`，全局偏移 = 分片内偏移 × 最大分片数 + 分片号。
* 消息编码契约：18 字段定长布局，长度唯一来源 `calculateMessageLength`，含 COMMIT_OFFSET 字段。
* 刷盘与组提交：`GroupFlusher` 双队列交换，`FlushWatcher` 超时兜底。
* 分发流水线：每个分片单线程，按文件批量读，`DecodeService` 与 `DispatchService` 骨架。
* ConsumeQueue 与队列偏移：定长 `QueueUnit`，`QueueOffset` 快照与恢复（进行中，未提交）。
* 崩溃恢复：三种恢复模式，abort 文件，脏文件清理。
* 定时轮、事务、pop / ack：`TimerLog` 与时间轮，半消息与回查，`ReceiptHandle`。
* 存算分离与云存储：`TransferService`、OSS、Raft（规划中）。

## 工作笔记

`brainstorm/` 放头脑风暴与专题分析，不算正篇，不受文章地图的编号约束。

* [头脑风暴：framework 涉及的内容](brainstorm/framework-contents.md) — 关键词全覆盖地图与缺口清单。
* [深入分析：框架是什么？](brainstorm/what-is-framework.md) — 四要素、成熟度四级、三种时间。
* [Framework 脑图](../img/framework/framework-mindmap.png) — 六个分支的全景，源文件是 `docs/article/img/framework/framework-mindmap.json`。
* [框架的元素脑图](../img/framework/framework-elements-mindmap.png) — 按元素分支：定义、底座、工具、容器、热点、约定、守护、层次与范围，源文件是 `docs/article/img/framework/framework-elements-mindmap.json`。
