# 命名约定与分层约定

> 框架设计系列 · 第 10 篇 · [目录](README.md)

> 约定要靠机制，而不是靠自觉。改名留痕、固定后缀、包名即层次。

命名是框架最小的设计单元。一个类叫什么，决定了新人能不能猜到它在哪、干什么。这一篇讲 wolfmq 的三条命名纪律和它们的现状。

<img src="/docs/article/img/framework/naming-and-rules.png" alt="后缀词表计数与 @renamed 改名链案例" />

## 一、改名留痕：`@renamed`

改名会让 git blame 断线、让老读者迷路。两个项目的对策相同：自定义 `@renamed from X to Y` 注解写在 Javadoc 里。wolfmq 主代码 42 处，rocketmq-wolf 42 个文件。三个典型案例：

* `ConsumeQueueGateway` → `Manager` → `Proxy` → `Facade`：四代名字留在 `ConsumeQueueFacade` 的 Javadoc 里，架构意图（门面）与演进路径同时可见；
* `PutMessageLock` → `CommitLogLock`：从"实现细节"升格为"领域概念"；
* `MixAll` → `MQConstants`：从"什么都能装"到"只装常量"。

## 二、后缀词表

主代码（HEAD）的固定后缀与计数：

| 后缀 | 数量 | 含义 |
|---|---|---|
| `Bootstrap` | 35 | 一组组件的装配入口，注册进 `LifecycleManager` |
| `Handler` | 18 | 分发链上的处理器（`CommitHandler`、RPC processor 旁路） |
| `Facade` | 10 | 门面：收敛多个实现，对外一个入口 |
| `Lock` | 9 | 领域锁设施（`CommitLogLock`、`EnqueueLock`……） |

看到后缀就能预判职责与位置：`XxxBootstrap` 在装配层，`XxxFacade` 收敛实现，`XxxHandler` 在链上。

## 三、分层约定：写在包名里

第 7 篇的四层（api / infra / domain / server）目前只存在于包名与 import 纪律中——`test/architecture` 模块还没有任何测试源码。也就是说：**约定尚未变成测试**。domain → server 的 4 处反向 import（第 7 篇实测）没有机制能拦住它们。把"infra 不得依赖上层""domain 不得 import server"写成 ArchUnit 类的用例，是这个模块的规划用途，也是本篇标题里"守护规划中"的含义。

## 四、RocketMQ 对照

上游没有留痕习惯——改名就是改名，历史靠 commit message 考古；后缀使用随意（`Service`、`Manager`、`Processor` 语义重叠）。rocketmq-wolf 发明了 `@renamed` 注解来补这个缺口，wolfmq 继承了它。这个注解本身不参与编译，价值全在"读代码的人"——框架的约定最终都是写给人的。

## 系列

* 上一篇：[存储的接缝](storage-contracts.md)
* 下一篇：[测试支撑](test-support.md)
