# 领域层抽象

> 框架设计系列 · 第 8 篇 · [目录](README.md)

> 领域层的价值是把 MQ 概念变成代码里的通用语言。接口定义在 common，实现放进 store 与 broker。

分层解决"代码放哪"，领域层解决"概念叫什么"。这一篇讲 wolfmq 的领域对象、异常约定和服务接口的三层结构——存算分离在接口层的落点。

<img src="/docs/article/img/framework/domain-abstraction.png" alt="服务接口的三层链：common 契约到 store 实现到 broker 的 Embed/Remote" />

## 一、领域对象

* `Message` / `MessageBO` / `MessagePO`：一个消息的三种身份——对外模型、编码缓冲对象、持久化对象；
* `QueueUnit`：ConsumeQueue 的定长单元（queueOffset、commitOffset、tagsCode、messageSize……）；
* `CommitEvent`：分发线程交给 handler 的事件。

对象名即通用语言：看到 `QueueUnit` 就知道是索引项，看到 `CommitEvent` 就知道是分发事件，不需要读实现。

## 二、DTO 与异常约定

DTO 按"进出"命名：Enqueue* / Dequeue* 系列、`InsertResult` / `InsertStatus`。异常有约定：写路径的失败用状态不用异常——`insert` 返回 `InsertStatus`（END_OF_FILE、MESSAGE_ILLEGAL……），由调用方决定映射成 `EnqueueException` 还是触发文件滚动；wolf 侧的异常体系分 `BusinessException`（业务可预期）、`SystemException`（系统级）、`StartupException`（装配期）。

## 三、服务接口的三层链

store 与 broker 之间的每类能力都走同一条链（以 topic 为例）：

```text
common/server/store/api/TopicStore        ← 契约（11 个接口在这层）
store/api/TopicStoreImpl                  ← store 侧实现（7 个 Impl）
broker/infra/store/TopicStore             ← broker 侧同名片（6 个接口）
broker/infra/embed|remote/Embed|Remote*Store ← 两套实现
```

common 的 `server/store/api` 有 11 个契约接口：`MQStore`、`CommitLogStore`、`ConsumeQueueStore`、`TopicStore`、`SubscriptionStore`、`ConsumeOffsetStore`、`ConsumeOrderStore`、`TimerStore`、`KVStore`、`TaskStore`，加 meta 下的 `AckStore`。

broker 侧每个接口有 **Embed 与 Remote 两套实现**：内嵌时直调进程内的 `*Impl`，远程时经 rpc 调 store 进程。存算分离不需要新架构，只需要这对实现——同一份业务代码（producer/consumer/transaction）感知不到后面接的是哪种。

## 四、为什么契约在 common

如果契约放在 store 模块，broker 就得依赖 store——上游正是这样（broker 直接构造 `DefaultMessageStore`），store 永远只能是库。契约上提到 common 之后：store 可以独立成进程（有自己的 `main()`、RPC server、注册），broker 可以选择内嵌或远程，registry 与 store 平级。模块依赖方向（第 3、7 篇）是被这个接口决定撑起来的。

## 五、RocketMQ 对照

上游把契约与实现平铺在 store 根包：`MessageStore` 接口旁边就是 `DefaultMessageStore` 与全部 DTO，broker 直接持有实现类。rocketmq-wolf 把契约与插件钩子收进 `api/` 包，是走向"契约先行"的第一步；wolfmq 把契约再上提一层到 common，配合 Embed/Remote 才有了部署形态的自由。

## 系列

* 上一篇：[模块结构与分层](layering.md)
* 下一篇：[存储的接缝](storage-contracts.md)
