# WolfMQ 框架全景

> 框架设计系列 · 第 3 篇 · [目录](README.md)

> 一个微框架，一个共享内核，三个节点。

<img src="/docs/article/img/framework/framework-modules.png" alt="WolfMQ 模块依赖图：distribution 到 broker/registry 到 store/rpc 到 common 到 wolf-common" />

上一篇讲了重写换来的自由。这一篇把 WolfMQ 的骨架完整铺开：有哪些模块、依赖朝哪个方向流、三个节点怎么共用同一套装配。前两篇是"为什么"，从这篇开始是"是什么"。

## 一、八个 Maven 模块

| 模块 | 依赖 | 职责 |
|---|---|---|
| `common` | wolf-common | 共享内核：配置模型、领域对象与接口、foundation 原语、可观测性、测试 Mock |
| `rpc` | common | 网络层：移植的 remoting、gRPC 栈、registry/store 客户端 |
| `registry` | common, rpc | 注册中心：store/broker 注册、路由表、心跳过期 |
| `store` | common, rpc | 存储引擎：CommitLog、刷盘、分发、ConsumeQueue、索引、定时轮、HA |
| `broker` | common, rpc, **store** | 业务层：producer/consumer、事务、定时转发、重试/死信、gRPC 服务 |
| `test` | 按需 | api / integration / e2e / performance / quality / stability / architecture |
| `learn` | 按需 | hello / minimq / minikv / minirpc / miniregistry / raftkv 教学副本 |
| `distribution` | broker, registry | 打包：`bin/` 脚本 + 三份 yml 配置 |

依赖方向只有三种：`wolfmq-common`、`wolfmq-rpc`、（仅 broker 的）`wolfmq-store`。<br />
**registry 与 store 平级、互不依赖；broker 是唯一依赖 store 的节点**——因为 broker 支持把 store 内嵌进同一个进程。除此之外，节点之间只通过 rpc 里的客户端接口对话。

## 二、三个节点，同一套装配

`Store`、`Broker`、`Registry` 三个入口类形状一致：

* 实现 wolf 的 `Lifecycle`，持有一个 `ApplicationContext`；
* 各有一份 `ComponentRegister`，把组件按顺序注册进 `LifecycleManager`；
* 注册顺序决定初始化与启动顺序，关闭逆序（下一篇展开）。

以 registry 的注册顺序为例（`registry/server/ComponentRegister.java`）：

```java
registerExecutor();        // 线程池
registerHaClient();        // 主从切换通知
manager.register(new PropertyBootstrap(context));
manager.register(new KVBootstrap(context));
manager.register(new StoreBootstrap(context));
manager.register(new BrokerBootstrap());
manager.register(new RpcBootstrap(context));
```

类上的注释写着这个模式的全部约定：*The order of registration is important.*

## 三、共享内核里有什么

`common` 是唯一被所有模块依赖的模块，它的包结构就是框架要素的落点：

* `config/` — 三份 yml（`store.yml` / `broker.yml` / `registry.yml`）映射成的配置类，按领域聚合；
* `domain/` — MQ 领域对象与领域服务接口（message、commitlog、consumequeue、offset、timer、transaction…）；
* `foundation/` — 没有业务语义的原语：mmap 接口、锁、KV SPI、异常、常量；
* `monitor/` — trace / metrics / telemetry / alert / logs / context；
* `server/` — store 与 broker 之间的 API 契约（`*Store` 接口）与服务状态；
* `testing/` — 跨模块共用的 Mock。

契约放在 common 而不是 store，是存算分离的第一个决定：broker 只依赖契约，才能在"内嵌"与"远程"两种形态间切换（细节在第 8 篇）。

## 四、一条消息的路径

模块级走一遍（各环节的内部设计属于存储专题）：

1. producer → broker（gRPC，RocketMQ v2 protobuf）；
2. broker → store：内嵌形态直调 `MQStore` 接口，远程形态经 rpc 到 store 进程；
3. store 写 CommitLog（分片，见第 7 篇的偏移编码）；
4. 每个分片一个分发线程，把记录同步交给 `CommitHandler`——ConsumeQueue、Index、Compaction 各自构建自己的数据；
5. consumer → broker → store 读（ConsumeQueue 定位 + CommitLog 回读）。

## 五、版本从哪来

wolfmq 每个 `pom.xml` 都没有版本号：根 pom 继承 wolf 的 `wolf-boot-parent`（就是 wolf 仓库的 `boot/` 模块），它下面 9 个 BOM 模块统一管理所有依赖版本。wolfmq 与 wolf 都在 0.1.1 线上，跨项目版本不会漂移（详见第 6 篇）。

## 六、RocketMQ 对照

上游 broker 与 store 的关系是"库"：`BrokerController` 直接构造 `DefaultMessageStore`，store 无法脱离 broker 进程存在；namesrv 是另一个独立进程，但 broker 访问它只靠 remoting 客户端。<br />
wolfmq 把 store 做成了独立进程（`Store` 有自己的 `main()`、自己的 RPC server、向 registry 注册），broker 侧保留 embed 形态——**同一个接口契约，两种部署形态**。这是存算分离在结构层的第一步，接口层的落点在第 8 篇。

## 系列

* 上一篇：[重构 RocketMQ，重写 WolfMQ](refactor-vs-rewrite.md)
* 下一篇：[生命周期与组件装配](lifecycle-and-assembly.md)
