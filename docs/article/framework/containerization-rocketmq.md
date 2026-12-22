# 容器化（中）：RocketMQ——手写的容器

> 框架设计系列 · 第 22 篇 · [目录](README.md)

> RocketMQ 的主代码没有一行 Spring：登记、装配、生命周期这三件容器的本职工作，全部由一个 2997 行的 `BrokerController` 手工完成。它省掉了所有抽象开销，也把顺序和耦合压进了同一个类——proxy 是它给自己补的第一课。

<img src="/docs/article/img/framework/containerization-rocketmq.png" alt="RocketMQ 的手写容器与 proxy 双模切换" />

## 一、容器化的四层

容器能接管的事，由浅入深有四层：

1. **登记与查找。** 按类型存取对象，代替单例和全局变量。
2. **生命周期策略。** 按序启动、逆序关闭，顺序只写一次。
3. **装配。** 谁来构造谁，依赖怎么给。
4. **作用域、代理与切面。** 对象的多种活法，与横切能力。

容器化是程度问题，不是开关。看一个系统到了第几层，看的是"这类事由谁做"：使用方、某个大类、还是统一策略。

## 二、Spring：容器的完整形态

Spring 把四层全占了：`BeanFactory` 到 `ApplicationContext` 负责登记与查找；构造器与 Setter 注入负责装配；`InitializingBean`、`DisposableBean`、`BeanPostProcessor`、`@PostConstruct`/`@PreDestroy` 是生命周期挂载点；作用域、AOP 代理、事件广播是第四层。流水线分几站、扩展点插在哪一站，见[容器化（上）：Spring 容器](spring-container.md)。

方向上还有一条分界线。Martin Fowler 在 2004 年把容器分成两派：**查找式**（Service Locator）与**注入式**（Dependency Injection）。查找式的每个使用者都依赖容器本身；组件要跨应用共享时，注入式更好——依赖写在构造函数里，看得见。应用内部自用，查找式反而简单直接。

Spring 的代价是反射、代理与元数据扫描。请求级的 Web 应用无感；每条消息都要过的热路径就嫌重。这是 MQ 框架不照搬 Spring 的原因，也是 RocketMQ 的起点：**上游主代码里 `org.springframework` 的 import 是 0 处。**

## 三、BrokerController：手写的容器

四层对照上游的做法：

* **登记与查找：字段就是登记表。** `BrokerConfig`、`PopConsumerService` 这些对象全是 `BrokerController` 的字段，拿对象就是读字段。容器还套容器：`DefaultMessageStore` 自己又持有一批 final 字段——`MessageStoreConfig`、`AllocateMappedFileService`、`TransientStorePool`、分发器列表、钩子列表。二级容器的查找路径是"controller 的字段 → store 的字段"。
* **装配：initialize 链。** 谁先构造谁，写在 `initialize()` 系列方法体里，顺序用调用顺序表达。
* **生命周期：手写的逆序表。** `shutdownBasicService()` 281 行、55 次 `.shutdown()`，谁先谁后靠人维护——第 4 篇用它对照过 `LifecycleManager` 的两段循环。
* **插件与线程容器：处理器表与调度器。** `BrokerController` 里 64 处 `registerProcessor` 调用把请求映射到处理器；3 个 `ScheduledExecutorService` 字段承载周期任务。挂载点还有 hook：`DefaultMessageStore` 持有 `PutMessageHook` 列表。

结果是一个"意外的框架"（第 1 篇的提法）：它握着控制流，处理器通过回调它拿依赖——25 个处理器文件里有 24 个引用了它。集中度的另一个数据：`ServiceThread` 在上游主代码有 54 个子类，启停协议全压在基类上。

## 四、依赖解耦：proxy 的双模切换

proxy 是上游最接近容器化的部分。上图右半从左到右是三步。

**第一步，把启停收进一条链。** `ProxyStartup` 内部有一个 `ProxyStartAndShutdown`（继承 `AbstractStartAndShutdown`）：证书管理器、gRPC 服务、remoting 服务、管理端服务、指标、`messagingProcessor`、嵌入式 broker 包装，逐个 `appendStartAndShutdown`，统一 start、统一 shutdown。这就是第二层生命周期策略——上游在 broker 里没有做的，在 proxy 里做了。

**第二步，接口先行。** `DefaultMessagingProcessor` 的六个业务处理器（Producer / Consumer / Transaction / Client / RequestBroker / ReceiptHandle）只认识 `ServiceManager` 接口，而且每个处理器带自己的线程池。`ServiceManagerFactory.createForLocalMode(brokerController, rpcHook)` 与 `createForClusterMode()` 按配置造出实现——处理器代码一行不改。

**第三步，两条拓扑。** 集群模式 `ClusterServiceManager`：持 4 个 `MQClientAPIFactory`（messaging / operation / transaction / liteSubscription，落到 client 模块的 `MQClientAPIExt`），全部远程访问。本地模式 `LocalServiceManager`：直接持有 `BrokerController`，把 broker 嵌进同一进程。

解耦的收益是可替换，性能的收益在本地模式：proxy 与 broker 之间没有网络跳。部署形态决定选哪条，配置一行。

## 五、性能平衡：抽象放在装配期，不放在消息路径

上游的取舍可以概括成一句话：**热路径零抽象，装配期才允许抽象。**

* 消息路径上没有容器：字段直引、方法直调，无反射、无代理、无查找。这一点上，上游和 Spring 应用完全不同——和下一篇的 wolfmq 完全相同。
* 抽象只用在两处：一次性决策（本地/集群双模）与横切顺序（统一启停链）。都发生在启动期。
* 代价不在性能，在演进：2997 行的编排者、281 行的手写逆序表、24 比 25 的处理器耦合。改一个装配顺序，要先读懂整条 initialize 链。

## 六、对照：Spring 与 BrokerController 逐层对齐

| 层 | Spring | RocketMQ |
|---|---|---|
| 登记与查找 | 容器按类型存取 | 字段就是登记表 |
| 生命周期 | 回调挂载点，容器执行 | `shutdownBasicService()` 手写 281 行 |
| 装配 | 注入，依赖在构造函数里 | initialize 链，顺序在方法体里 |
| 作用域 / 代理 / 切面 | 有 | 无（热路径不留抽象） |

查找式与注入式的那条线也在这里：`BrokerController` 既是容器又是使用者，24/25 的处理器引用它——Fowler 说的"每个使用者都依赖 locator"，以最极端的形态成立。proxy 的 `ServiceManager` 是上游自己给出的修正：先把接口立起来，再谈两种实现。

## 系列

* 上一篇：[容器化（上）：Spring 容器——一条流水线，三级扩展点](spring-container.md)
* 下一篇：[容器化（下）：WolfMQ——容器做薄，装配做实](containerization-wolfmq.md)
