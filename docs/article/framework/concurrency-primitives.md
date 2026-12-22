# ServiceThread 与并发原语

> 框架设计系列 · 第 5 篇 · [目录](README.md)

> MQ 的后台线程几乎都是"可唤醒的循环"。把循环做成基类，业务线程只剩循环体。

<img src="/docs/article/img/framework/service-thread.png" alt="ServiceThread 的等待-唤醒循环与 32 个子类的职责分组" />

数一数 wolfmq 里的后台线程：刷盘、分发、文件预分配、HA 同步、定时轮转发、事务回查、死信复活……它们的骨架完全一样：等条件、干活、可被外部唤醒、可干净停机。这一篇讲框架怎么把"可唤醒的循环"做成一个基类，以及锁为什么是一种领域设施。

## 一、32 个子类说明的必要性

wolfmq 主代码有 **32 个** `ServiceThread` 子类，按职责分：

* 刷盘与分发：`Flusher`、`FlushWatcher`、`ConsumeQueueFlusher`、`CommitListener`（每个 CommitLog 分片一个）、`DecodeService`、`DispatchService`；
* HA：`CommitLogSynchronizer`、`CommitLogTransfer`、`SlaveOffsetReceiver`、`DefaultHAClient`、`FlowMonitor`、`StateMonitor`；
* 定时轮转发：`TimerTaskSaver` / `TimerTaskScanner` / `TimerTaskScheduler` / `TimerMessageProducer` / `TimerQueueConsumer`；
* 其他：`AllocateMappedFileService`（文件预分配）、`TransactionChecker`（事务回查）、`ReviveThread`（死信复活）、`NettyEventExecutor`（连接事件）、`DequeueLock`（pop 路径的队列锁兼等待器）。

没有这个基类，就是 32 份复制粘贴的启停与唤醒代码；有了它，子类只写循环体。

## 二、基类的形状

`ServiceThread`（wolf `lang/concurrent/thread/`）同时实现 `Runnable` 与 `Lifecycle`，核心是三件事：

```java
// 唤醒：外部线程调用，置位并放行等待
public void wakeup() {
    if (hasNotified.compareAndSet(false, true)) {
        waitPoint.countDown();
    }
}

// 等待：循环体在两批工作之间调用
protected void await(long interval) {
    if (hasNotified.compareAndSet(true, false)) {   // 已被唤醒，不等
        this.postAwait();
        return;
    }
    waitPoint.reset();
    try {
        waitPoint.await(interval, TimeUnit.MILLISECONDS); // 限时等待
    } finally {
        hasNotified.set(false);
        this.postAwait();
    }
}
```

加上停机协议：`shutdown()` 先置 `stopped`、再 `wakeup()` 把线程从等待里踢出来、最后 `join`（默认等 90 秒）。`started` 用 `AtomicBoolean` CAS 守护，线程可以重启。

子类的用法看一个真实例子——`CommitListener`，每个 CommitLog 分片一个分发线程：

```java
@Override
public void run() {
    while (!this.isStopped()) {
        try {
            if (!hasNewEvent()) {
                await(commitConfig.getDispatchInterval()); // 没事件，睡
                continue;
            }
            this.dispatch();          // 有事件，按文件批量读、逐条分发
            ThreadUtil.sleep(1);
        } catch (Exception e) {
            log.error(...);
        }
    }
}
```

类注释里写明了线程模型带来的正确性：每分片单线程按序读、同步交给 handler，**顺序由线程模型保证，水位由 `AtomicLong` 记录**，不需要额外的并发控制。

## 三、唤醒逻辑拆出去：`WakeupCoordinator`

不是所有等待都是"一个线程等一件事"。HA 场景里一组线程等同一批事件，等待位按线程分开管理更干净，wolf 把这块拆成了独立的 `WakeupCoordinator`：`notifyFlag` CAS + 按线程的 `waitingMap`，`await` / `awaitAll` / `wakeup` / `wakeupAll`。它出自 RocketMQ 的 `ServiceThread` 同源代码——rocketmq-wolf 的 `common/lang/thread` 演变而来，wolf 把"等待唤醒"从线程骨架里分成了可组合的对象。

## 四、锁是领域设施

锁放在 `common/foundation/lock/`，按领域分组，而不是散在实现里：

* `commitlog/CommitLogLock` 接口 + 两实现。`CommitLogReentrantLock` 是默认；`CommitLogSpinLock` 用 `AtomicBoolean` CAS 自旋，类注释直说适用条件：*suggest using this with low race conditions*。`FileCommitLog` 构造函数注入，选型是配置决定，测试可以替换。
* `queue/EnqueueLock`：32 条 `ReentrantLock` 按 `topic@queueId` 的哈希分片——队列偏移的分配要按队列串行，但不能一个全局锁把所有队列串起来。
* `queue/DequeueLock`：pop 路径的 per-queue 锁，继承 `ServiceThread`，把"加锁"和"等待唤醒"合成一个对象。

为什么锁要放 common、要做成接口：写路径的锁策略是消息队列最重要的选型之一，它影响吞吐也影响刷盘语义；把它做成可注入的领域设施，基准测试（第 16 篇）才能对着真实代码量。

## 五、选型靠数据，不靠感觉

spin 还是 reentrant，atomic 还是 adder，机制上可以讲出一堆权衡（CAS 自旋不睡但烧核；park/unpark 省核但有上下切换税），**结论必须来自基准**。

这部分的基准在 `test/performance` 的 JMH 模块：锁的对比、计数器的对比、并发 Map 的对比。如实标注：截至本文基线（afab80067），11 个基准里只有 `CounterMapBenchmark` 已提交，其余在工作区整理归档中——数据等归档随基准一起进仓库，本文不引用未提交的数字。

## 六、RocketMQ 对照

`ServiceThread` 与 RocketMQ 的同名类同源，wolf 做了两处改造：`started` CAS 让线程可重启；唤醒逻辑拆成 `WakeupCoordinator` 可组合。<br />
锁的差异更有代表性：上游的 `PutMessageLock` / `PutMessageSpinLock` 平铺在 store 根包里，是 store 的内部实现；wolfmq 收进 `common/foundation/lock/commitlog/` 并改名 `CommitLogLock`（`@renamed` 留痕），从实现细节升格为领域设施。

## 系列

* 上一篇：[生命周期与组件装配](lifecycle-and-assembly.md)
* 下一篇：[工具层、Buffer 与依赖管理](utils-buffer-and-deps.md)
