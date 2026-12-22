# 重构 RocketMQ，重写 WolfMQ

> 框架设计系列 · 第 2 篇 · [目录](README.md)

> 重构解决"可读"，重写才解决"结构"。

<img src="/docs/article/img/framework/refactor-vs-rewrite.png" alt="重构侧与重写侧对比：rocketmq-wolf 的成果与边界，wolfmq 的自由与代价" />

上一篇末尾留了一个问题：rocketmq-wolf 花了 3 个人 8 个月做可读性重构，收益巨大，为什么还要从零重写？<br />
这一篇讲清楚重构能做到什么、做不到什么，以及重写用什么代价换什么自由。

## 一、重构做到了什么

rocketmq-wolf（RocketMQ 5.2.x 的重构分支，生产在用，支撑 500 万+ 订单/天）的 README 自述与本仓可核的事实：

* 约 10W+ 行代码优化，主要是可读性；3 人小组、8 个月代码阅读与文档记录。
* 拆大类大方法：`BrokerController` 一个对象 3000 行、125 个依赖对象；一个方法 500 行、异步回调、12 层嵌套。拆之前先把 125 个依赖对象的关系画成图。
* 画了 200+ 张图，为了自己理解，也为了让团队一起理解。
* 改名用自定义的 `@renamed from X to Y` 注解留痕，全分支 42 个文件带着这个注解。例如：

```java
/**
 * @renamed from addCk to addCheckPoint
 * @renamed from brokerOutApi to ClusterClient
 */
```

* 最重要的结构成果：把 store 与 broker 重新排成 **api / infra / domain / server** 四层——api 放对外契约，infra 放没有业务语义的基础设施，domain 放领域逻辑，server 放装配与运维。

这套四层后来原样长在了 wolfmq 的 store 与 broker 上（见第 7 篇）。

## 二、重构的边界

重构保住了 `org.apache.rocketmq` 的包名和协议兼容，这也划定了它能动什么：

* **依赖方向动不了。** broker 直接构造 `DefaultMessageStore`，store 是 broker 的库；要让 store 独立成进程，所有调用方都得跟着改，兼容就没了。
* **磁盘格式动不了。** ConsumeQueue 的定长单元、CommitLog 的记录布局、checkpoint 文件，都被存量集群的磁盘绑死。
* **偏移模型动不了。** 单 CommitLog 的全局偏移贯穿消息、索引、消费位点，改模型等于改协议。
* **类名可以改，行为不能改。** `@renamed` 留痕恰恰说明：重构的产出是"更好读的同一套行为"。

一句话：重构能让代码变干净，但每个结构决策都被兼容性押着。

## 三、重写换来了什么

WolfMQ 从零写，没有存量集群要兼容，上面四条边界全部打开：

* **模块依赖重新定向。** registry 与 store 平级、互不依赖，broker 是唯一依赖 store 的节点（为内嵌部署）；三个节点同一套装配模式（见第 3、4 篇）。
* **CommitLog 分片。** `CommitLogManager` 持有一个分片数组，每个分片一条 `FileCommitLog`；`OffsetCodec` 把分片内偏移编成全局偏移：`全局偏移 = 分片内偏移 × 最大分片数 + 分片号`。单 CommitLog 的写入锁竞争就此拆开。
* **消息布局自定。** 18 字段定长布局，长度唯一来源是 `calculateMessageLength`；解码器字段表里为 wolfmq 自己的语义留了字段位（第 7 位 `COMMIT_OFFSET`）。
* **底座成框架。** `ServiceThread`、`Lifecycle` 这类原来藏在 RocketMQ 内部的设施，沉淀进 wolf 成为公开的框架能力（见第 4、5 篇）。

## 四、代价

重写不是免费的，如实列出：

* **测试与生态重建。** 上游攒了多年的兼容矩阵（客户端、运维工具、各种边界行为）全部清零，只能靠自己的测试体系从零攒（见第 11 篇）。
* **协议栈在过渡态。** 目前移植的 remoting 与 gRPC 并存：Registry、Store 走自有 RPC，Broker 的前端是 gRPC，netty 版 `BrokerServer` 还是空壳（见第 12 篇）。
* **放弃即插即用。** 不能拿去替换一个在跑的 RocketMQ 集群。这是产品定位的选择：Clean-RocketMQ 的价值在结构，不在兼容。

## 五、RocketMQ 对照

把两个项目的产出摆在一起，分界线就清楚了：

| | rocketmq-wolf（重构） | wolfmq（重写） |
|---|---|---|
| 包名与协议 | 保留，兼容存量 | 自己的命名空间 |
| 结构 | 四层梳理清楚 | 四层 + 模块依赖重定向 + 分片存储 |
| 改名 | `@renamed` 留痕 | 同样的留痕习惯（42 处） |
| 风险 | 低（行为不变） | 高（行为重建，测试兜底） |

## 六、一句话

**读懂是前提，重构是路径，重写才有自由。**<br />
自由是靠放弃兼容买来的；买来之后，能不能持续保持简洁——这是框架设计系列剩下篇章要回答的问题。

## 系列

* 上一篇：[消息队列的"框架"指什么](what-is-framework.md)
* 下一篇：[WolfMQ 框架全景](framework-overview.md)
