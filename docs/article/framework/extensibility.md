# 扩展性：接缝在哪里

> 框架设计系列 · 第 16 篇 · [目录](README.md)

> 扩展性等于接缝的数量乘以接缝的清晰度。

横切第一篇。扩展性不是"支持插件"四个字，而是每个变化点都有明确的接缝。这一篇盘点 wolfmq 的接缝清单。

<img src="/docs/article/img/framework/extensibility.png" alt="wolfmq 的扩展接缝地图" />

## 一、接缝清单

| 接缝 | 位置 | 现有实现 |
|---|---|---|
| 分发扩展 | `CommitHandler` | ConsumeQueue / Index / Filter / Compaction / Transfer 五个 |
| 刷盘策略 | `FlushManager` 注入 | Default / Empty / SyncFlushManager，测试可自定义 |
| 存储后端 | ConsumeQueue / Checkpoint / Index / Timer 的 Factory | file·rocksdb·cloud·error 等（第 9 篇） |
| 锁策略 | `CommitLogLock` | Reentrant / Spin |
| 路由交换 | `exchange/strategy/` | Direct / Fanout / Header / Topic 四种 |
| 链路追踪 | `Tracer` | noop / open / wolf 三种 |
| 网络 | `RpcProcessor` / `RpcHook` / `RpcListener` | 三节点各自的处理器集合 |
| 部署形态 | Embed / Remote | broker 双实现（第 8 篇） |

## 二、接缝的清晰度

数量只是一半。另一半是清晰度：每个接缝有契约（common 接口）、有默认实现、有替换入口（构造注入或 Factory）。以 `CommitHandler` 为例：接口在 common 的 `domain/commitlog/dispatch/`，注册在 `CommitHandlerManager`，分发线程同步调用——新增索引类型不需要理解分发线程的内部结构。

## 三、尚未打开的门

两处未兑现（第 9 篇如实记录）：`ConsumeQueueFactory` 固定返回 `FileConsumeQueue`，运行时换后端还未接线；`DecodeService` / `DispatchService` 空壳。接缝在，门未开——这是"接缝数量乘以清晰度"里清晰度还没到位的部分。

## 四、RocketMQ 对照

上游的扩展走两条路：plugin（`MessageStoreFactory.build` 按配置选实现，`AbstractPluginMessageStore` 包装增强）与 hook（`PutMessageHook` 等）。粒度偏粗：整体替换存储，或挂几个钩子。wolfmq 的粒度更细——能力级接缝（换刷盘策略不用换存储，换锁不用碰别的）——代价是多一份接缝的维护义务。

## 系列

* 上一篇：[rocketmq 的视角：隐式的框架](perspective-rocketmq.md)
* 下一篇：[配置体系](config-system.md)
