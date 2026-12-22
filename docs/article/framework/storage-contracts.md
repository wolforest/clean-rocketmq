# 存储的接缝

> 框架设计系列 · 第 9 篇 · [目录](README.md)

> 存储内核不是框架，但存储的接缝是。写入、刷盘、分发、索引各有契约，实现才能替换，测试才能注入。

这一篇只讲契约——机制本身（分片、刷盘水位、崩溃恢复）属于存储专题，见文末候选池。

<img src="/docs/article/img/framework/storage-contracts.png" alt="四个存储契约与四类可插拔后端" />

## 一、四个契约

* **`CommitLog`**（common/domain/commitlog）：写路径的入口契约——`insert` / `select` / `selectBuffer` / 水位查询。实现是 `FileCommitLog`，每个分片一个实例（`CommitLogManager` 持数组）。
* **`MappedFile`**（common/foundation/mmap）：文件抽象——`write` / `commit` / `flush` 三个水位由 `AtomicIntegerFieldUpdater` 驱动，文件尾有 8 字节标记（`END_OF_FILE_MARKER_LENGTH`），滚动行为由它定义。
* **`FlushManager`**：刷盘策略契约。`FileCommitLog` 构造函数注入，默认 `DefaultFlushManager`（SYNC 走 `GroupFlusher` 组提交，ASYNC 走 `IntervalFlusher`）；测试和基准可以注入自己的策略——"组提交重试 1000×1ms"这类行为才能被隔离验证。
* **`CommitHandler`**：分发扩展点。每个分片的分发线程把 `CommitEvent` 同步交给 `CommitHandlerManager`，现有五个处理器：`ConsumeQueueCommitHandler`、`IndexCommitHandler`、`FilterCommitHandler`、`CompactionCommitHandler`、`TransferCommitHandler`——新增一种索引就是新增一个 handler，分发线程不用改。

## 二、四类可插拔后端

* **ConsumeQueue**：file / rocksdb / cloud / error 四实现。`ErrorConsumeQueue` 是个有意思的设计——队列创建失败时挂一个吞事件的 sink，主流程不炸；
* **Checkpoint**：file / mmap / rocksdb / memory 四存储（common 的 `checkpoint/store/`），memory 版专供测试；
* **Index**：file / rocksdb / memory / cloud 四实现；
* **Timer**：wheel（mmap 时间轮）/ rocksdb / blackhole 三实现，`BlackHoleTimer` 用于丢弃延时消息的场景。

后端选择的统一入口是各自的 Factory / Facade（`ConsumeQueueFacade`、`IndexService` 等）。

## 三、现状：接口先行，工厂未放开

如实记录两处"接缝有了、接线没接"：`ConsumeQueueFactory` 目前固定返回 `FileConsumeQueue`；分发的 `DecodeService` 与 `DispatchService` 是已提交的空壳（并行解码的骨架，未接线）。接口先行的收益当下在测试侧（可注入、可 Mock），运行时多后端切换是待兑现的承诺。

## 四、RocketMQ 对照

上游也有对应的件：`MappedFile` / `MappedFileQueue`、`FlushManager`（`FlushRealTimeService` / `GroupCommitService`）、`CommitLogDispatcher` + `DispatchRequest`。差别在形状：上游的 ConsumeQueue 实现选择散在 `MessageStoreConfig` 的分支里，插件式存储走 `MessageStoreFactory` 整体替换；wolfmq 把每个能力都做成独立接缝，粒度更细，代价是空壳与未接线（上面第三节）。

## 系列

* 上一篇：[领域层抽象](domain-abstraction.md)
* 下一篇：[命名约定与分层约定](naming-and-rules.md)
* 存储机制专题：[延伸候选池](README.md#延伸候选池存储内核留给存储专题)
