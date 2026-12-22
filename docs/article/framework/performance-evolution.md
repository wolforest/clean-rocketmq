# 性能进化体系

> 框架设计系列 · 第 19 篇 · [目录](README.md)

> 性能是设计出来的，也是量出来的。每个选型背后应该有一个基准。

wolfmq 的项目阶段里，"5 倍性能"排在核心代码之后（`docs/project/plan.md`）。性能目标怎么落地？答案是三层基准，让每个并发与 IO 选型都有数据背书。

<img src="/docs/article/img/framework/performance-evolution.png" alt="三层基准：JMH 基准、store 内基准、e2e 负载工具" />

## 一、三层基准

* **JMH 微基准**（`test/performance`，11 个类）：并发与 IO 原语级——锁（`CommitLogLockBenchmark`：reentrant vs spin）、计数器（`CounterBenchmark`：atomic / adder / accumulator）、并发 Map（get/set、merge、max）、队列（producer-consumer 布局矩阵）、Buffer 分配、mmap 插入（`MappedFileInsertBenchmark`：mmap vs channel，五种写入方式 × 六种长度）；
* **store 内基准**（`store/domain/commitlog/benchmark/`，已提交）：`InsertBenchmark`（单线程 / 分区每核 / 多线程 / 加锁）与 `CommitLogManagerBenchmark`（多分片 × 多 topic 的写入）——对着真实 `FileCommitLog` 量；
* **e2e 负载工具**（`test/e2e/benchmark/`）：`BenchmarkSuit` 对真实集群压测，报告归档。

## 二、归档习惯

每份基准配一份同名 .md，数据带着测试条件（线程数、临界区长度、机器状态）一起留——基准数字脱离条件就是误导。基线 afab80067 上 11 个 JMH 类里只有 `CounterMapBenchmark`（含 .md 归档）已提交，其余在工作区整理中；本文按约定不引用未提交的数字，结论等归档随基准进仓库。

## 三、基准与选型的闭环

第 5 篇的锁选型是现成的闭环案例：`CommitLogLockBenchmark` 参数化了临界区长度与并发度，`FileCommitLog.insert` 默认用 reentrant——选型由基准说话，而不是由直觉说话。等其余基准提交，本篇会补充正式的数据引用。

## 四、RocketMQ 对照

上游的性能验证主要靠压测工具与社区 benchmark，微基准体系不成规模。wolfmq 把基准当成框架要素来建（performance 是 test 的正式子模块，JMH 是一等公民）——与"能用数据就不用形容词"的写作约定同源：设计决策也要有数据版。

## 系列

* 上一篇：[可观测性挂钩](observability-hooks.md)
* 下一篇：[注册中心与主从](registry-and-ha.md)
