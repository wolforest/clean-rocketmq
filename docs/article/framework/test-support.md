# 测试支撑

> 框架设计系列 · 第 11 篇 · [目录](README.md)

> 可测试性是框架设计出来的结果，不是事后补出来的。

重写项目最缺的是上游攒了多年的兼容矩阵，测试体系只能自己从零建——框架能帮的就是把"能测"设计进接缝里。这一篇讲 wolfmq 的测试支撑。

<img src="/docs/article/img/framework/test-support.png" alt="测试子模块地图、公共 Mock 与可注入接缝" />

## 一、契约在 common，测试只依赖契约

第 8 篇的接口三层链在这里见效：测试只需要 common 的契约 + Mock，不需要真的 store。`common/testing/` 提供六个跨模块 Mock：`MessageMock`、`QueueMock`、`ConfigMock`、`ConsumeQueueMock`、`BlockMock`、`SlotMock`（定时轮两个）。任何模块的测试都能构造合法的领域对象，而不用拉起存储。

## 二、可注入的接缝

两处关键接缝让"不落盘的测试"成为常态：

* **`FlushManager` 可替换**：`FileCommitLog` 构造函数注入刷盘策略，测试用空实现或自定义策略，组提交、刷盘水位的行为都能隔离验证；
* **Checkpoint 有 memory 实现**：`MemoryCheckpointStore` 与 file / mmap / rocksdb 并列，位点持久化逻辑不用碰磁盘。

加上 `EmptyFlushManager` / `SyncFlushManager` 这类现成变体，存储引擎的核心路径可以在单测里跑全。

## 三、测试分模块

test 下七个子模块，按目标分层（HEAD 上已有测试源码的标注）：

| 子模块 | 目标 | 现状 |
|---|---|---|
| `api` | 对外接口契约 | 有 |
| `integration` | 跨模块集成 | 有 |
| `e2e` | 连真实集群的端到端 | 13 个测试类，最多 |
| `performance` | JMH 基准与负载工具 | 1 个已提交（第 19 篇） |
| `quality` | 质量度量 | 有 |
| `stability` | 稳定性 | 空壳 |
| `architecture` | 架构守护（分层规则） | 空壳（第 10 篇的"守护规划中"） |

各业务模块内部还有大量 `Base*IntegrationTest` 基类（`BaseCommitLogIntegrationTest`、`BaseConsumeQueueIntegrationTest`……），子类只声明场景。

## 四、learn：教学副本即最小用例

learn 模块六个迷你实现（`hello`、`minikv`、`minimq`、`minirpc`、`miniregistry`、`raftkv`），角色是双重的：对外是学习路径，对内是框架的最小用例——`minimq` 能跑通，说明 wolf 的生命周期、线程、网络原语在脱离完整项目后依然自洽。

## 五、RocketMQ 对照

上游的测试集中在各模块 src/test，没有独立的架构守护模块；测试支撑（Mock、夹具）散在各处。wolfmq 的差别是把"测试支撑"当成框架要素：Mock 放 common 全局共用，接缝为测试而设计（`FlushManager` 注入的注释里明说"serves the tests and benchmarks"）。

## 系列

* 上一篇：[命名约定与分层约定](naming-and-rules.md)
* 下一篇：[RPC 抽象](rpc-abstraction.md)
