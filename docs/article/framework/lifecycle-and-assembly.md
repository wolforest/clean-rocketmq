# 生命周期与组件装配

> 框架设计系列 · 第 4 篇 · [目录](README.md)

> 框架的第一要素是生命周期约定：谁先启动、谁后关闭，由注册顺序决定，而不是靠人记。

<img src="/docs/article/img/framework/lifecycle-assembly.png" alt="Lifecycle 状态流转与 store 的四层注册顺序" />

一个消息队列进程里有几十个组件：网络服务、后台线程、文件队列、注册客户端、HA 同步……启动顺序错了起不来，关闭顺序错了丢数据。这一篇讲 wolf 的生命周期约定，以及 wolfmq 怎么用它装配三个节点。

## 一、wolf 的 `Lifecycle`

接口很小，四个钩子加一组状态（摘录自 `cn.coderule.common.convention.service.Lifecycle`）：

```java
public interface Lifecycle {
    void start() throws Exception;
    void shutdown() throws Exception;

    default void initialize() throws Exception {}   // start 之前调用
    default void cleanup() throws Exception {}      // shutdown 之前调用

    enum State {
        INITIALIZING, STARTING, RUNNING,
        WAITING, ENDING, SHUTTING_DOWN, TERMINATED
    }
}
```

管理器 `LifecycleManager` 的语义只有两条：

* `initialize()` / `start()` 按注册顺序执行；
* `cleanup()` / `shutdown()` 按注册的**逆序**执行。

后注册的依赖先注册的，所以启动自底向上、关闭自顶向下——顺序对了，关停时就不会用到已关闭的组件。wolfmq 主代码里有 **75 个类**实现 `Lifecycle`，从 `Store` 本身到每个 flusher、每个 Bootstrap。

## 二、装配即注册：`ComponentRegister`

每个节点有一份 `ComponentRegister`，注册顺序就是架构分层。store 的顺序（`store/server/bootstrap/ComponentRegister.java`）：

```text
lib     EventBus
infra   NettyClient, StoreScheduler, AllocateMappedFileService,
        TransientPool(可选), StoreRegister
domain  Offset, Meta, CommitLog, Dispatcher,
        ConsumeQueue, Index, MQ, Timer
server  Rpc, HA
```

这个顺序不是随手排的：infra 先于 domain，因为文件服务与线程池是领域组件的依赖；Dispatcher 在 ConsumeQueue 之前，因为分发要把事件交给 ConsumeQueue 的 handler；Rpc 与 HA 最后，它们是对外服务的门。broker 与 registry 的 `ComponentRegister` 同构，只是组件清单不同（broker：NettyClient → BrokerRegister/RouteLoader → StoreBootstrap → Task → Route/Transaction/Producer/Timer/Consumer → gRPC）。

## 三、启动与停机：状态显式化

`Store` 的启停流程（摘录自 `store/Store.java`）：

```java
public void initialize() throws Exception {
    ...
    startupLock = new StartupLock(storeConfig.getPath().getLockFile());
    shutdownLock = new ShutdownLock(storeConfig.getPath().getAbortFile());
    initStoreState();
    componentManager = new ComponentRegister(context).register();
    componentManager.initialize();
}

public void start() throws Exception {
    startupLock.lock();
    shutdownLock.lock();
    componentManager.start();
    storeState.setServing(true);
}
```

两个文件锁把"进程是否在跑"和"上次是否干净停机"变成显式状态：

* `StartupLock` 防止同目录起两个 store 进程；
* `ShutdownLock` 就是 abort 文件：启动时它还锁着，说明上次没走完停机流程，`StoreState.shutdownSuccessfully = false`，恢复走慢路径（扫描）；反之走快路径（信任 checkpoint）。

框架层只负责把状态摆清楚——快慢路径怎么恢复数据，属于崩溃恢复（延伸候选池），这里不展开。

## 四、语义边界：异常会中断批次

`LifecycleManager` 的实现里，任何一个组件的钩子抛异常，异常会被包成 `RuntimeException` 直接抛出，**排在后面的组件不再执行**：

* 启动中断是合理的——起不来就别半死不活地服务；
* 关闭中断有代价：某个组件 shutdown 抛异常，它之后（注册序更早）的所有组件都不再关闭，文件句柄、线程、未刷数据留在原地。

这是当前的语义，不是疏漏，但它要求每个组件的 `shutdown()` 自己兜异常、自己保证幂等。wolfmq 里 `Registry.shutdown()` 用 try/catch 包住整批关闭，`Store.shutdown()` 则让异常向上抛——两种处理并存，约定还没完全统一。这个坑在 RocketMQ 上游同样存在（见下节对照），不是 wolf 特有的问题，但框架迟早要在"中断"与"尽力关完"之间选一个。

另一个观察：`Store`/`Broker` 的入口把 `initialize()` 与 `start()` 分开调用，`Registry` 则在 `start()` 里自调 `initialize()`。殊途同归，但两种形态并存也说明约定还在收敛。

## 五、RocketMQ 对照

上游的启停是"手工编排"：`BrokerController.initialize()` 系列方法手工串起所有依赖；停机的 `shutdownBasicService()` 有 **281 行、55 次 `.shutdown()` 调用**，每个组件判空、调用、顺序全靠人维护。加一个组件要改两处（启动一处、关闭一处），改错顺序要靠出问题才发现。<br />
`Lifecycle` + 注册顺序把这两处合成一处：组件自己声明钩子，顺序由注册行决定，review 一行注册代码就能看到依赖关系。

## 六、小结

* 生命周期是框架的第一约定：四个钩子、七种状态、注册顺序即启停顺序。
* 装配的产出是位置感：新组件该注册在哪一层，答案是唯一的。
* 文件锁把进程状态显式化，让恢复策略有依据。
* 待收敛：钩子异常的中断语义、入口的 initialize 形态。

## 系列

* 上一篇：[WolfMQ 框架全景](framework-overview.md)
* 下一篇：[ServiceThread 与并发原语](concurrency-primitives.md)
