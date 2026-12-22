# 头脑风暴：framework 涉及的内容

> 框架设计系列 · 工作笔记 · 2026-12-15 · [目录](../README.md) · 后续：[深入分析：框架是什么](what-is-framework.md)

<img src="/docs/article/img/framework/framework-mindmap.png" alt="Framework 脑图：六个分支——是什么、四要素、价值与成熟度、由什么组成、怎么建怎么维护、WolfMQ 的实践" />

目的：把"框架"涉及的关键词摊开，对照现有 20 篇找缺口。

数字口径：按关键词粗数的已提交主代码文件数（基线 afab80067，common / rpc / registry / store / broker 五个模块的 `src/main/java`）。只用来判断分量，不是精确统计——比如搜 `Timeout` 会把配置类也算进去。

状态：✓ 已有专篇　◐ 提过没单写　✗ 没写

## 结论

现有 20 篇把框架的**骨架**写完了：装配、分层、契约、约定。三块基本没碰：

1. **容错语义**——超时、重试、流控、熔断。代码量最大的一块空白。
2. **框架自身的工程学**——怎么评估、怎么演进版本、怎么构建发布、AI 时代意味着什么。
3. **安全**——代码里就是空白。

## 一、框架是什么（理念）

| 关键词 | 状态 |
|---|---|
| 扩展点与插件模型 | ✓ [16](../extensibility.md) |
| 控制反转：框架调你，而不是你调库（`Lifecycle` 钩子就是它） | ◐ [4](../lifecycle-and-assembly.md) 里是隐含的 |
| 约定优于配置：默认值、可逃逸 | ◐ |
| 框架 vs 库 vs 平台；微框架与大框架 | ◐ [1](../what-is-framework.md)、[13](../perspective-wolf.md) |
| 框架税：学习成本、抽象成本；抽象先行还是等需求 | ◐ [6](../utils-buffer-and-deps.md) 的 Buffer 案例、[9](../storage-contracts.md) |
| 框架评估：怎么量一个框架的好坏 | ✗ |

## 二、框架由什么组成（运行时）

| 关键词 | 状态 |
|---|---|
| 装配与生命周期 | ✓ [4](../lifecycle-and-assembly.md)、[21](../spring-container.md)、[22](../containerization-rocketmq.md)、[23](../containerization-wolfmq.md) |
| 并发控制：锁、CAS、队列 | ✓ [5](../concurrency-primitives.md) |
| 配置 | ✓ [17](../config-system.md) |
| 可观测性 | ✓ [18](../observability-hooks.md) |
| RPC 抽象 / 存储接缝 | ✓ [12](../rpc-abstraction.md) / [9](../storage-contracts.md) |
| 容器与依赖查找：`getBean` 式定位、循环依赖用 `Supplier` 延迟 | ✓ [21](../spring-container.md)、[22](../containerization-rocketmq.md)、[23](../containerization-wolfmq.md) |
| 进程内事件：`EventBus` 在 store 里被创建并放进容器，store 自己没有任何地方取用，全仓只有 broker 的 `ReviveBootstrap` 用了它——预留还是死件？ | ◐ |
| 线程模型：可唤醒循环有了；线程池、调度器、优雅停机的统一约定没单写 | ◐ 5 |
| 内存与池化：Buffer 有了；引用计数（2）、堆外内存治理没写 | ◐ 6 |
| **容错语义：超时（53）、重试（35）、流控与信号量（15）、熔断与故障规避（5）** | ✗ |
| 序列化与线协议（13）；入参校验（23） | ✗ |
| 版本与兼容：`MQVersion`、协议版本、磁盘格式升级 | ✗ |
| 状态机：wolf 有 `sm` 模块，wolfmq 2 个文件在用 | ✗ |
| 安全：ACL / 鉴权主代码 0 处，只有 TLS（2） | ✗ 代码空白 |
| 时间：时间轮、定时调度 | 候选池 |

## 三、框架怎么建、怎么维护（工程）

| 关键词 | 状态 |
|---|---|
| 分层 / 命名 / 依赖管理 / 规则守护 / 测试 / 性能 | ✓ [7](../layering.md) / [10](../naming-and-rules.md) / 6 / 10 / [11](../test-support.md) / [19](../performance-evolution.md) |
| 重构方法论：读懂 → 重构 → 沉淀 → 重写 | ✓ [1](../what-is-framework.md)、[2](../refactor-vs-rewrite.md) |
| 文档与知识沉淀：200+ 张图、改名留痕 | ◐ 2、10 |
| 学习路径：learn 的六个 mini 实现 | ◐ 11 |
| 框架与业务的边界："框架沉淀，大隐于市" | ◐ [13](../perspective-wolf.md) |
| 过度设计与框架债务：空壳、未接线的门 | ◐ 7、9、16 |
| 构建与发布：distribution、bin 脚本、JVM 参数 | ✗ |
| 版本演进与废弃策略：API 稳定性、`@renamed` 的另一面 | ✗ |
| AI 时代的框架：约定让代码库对 AI 可导航 | ✗ |

## 四、最值得补的五个

按价值排序。只是候选，没有动笔。

1. **容错语义。** 代码量最大的空白，也是"后台服务框架"最硬的部分：超时与重试、流控与背压、熔断与故障规避，够拆两到三篇。
2. **框架评估。** 系列里全是"是什么"，缺"怎么判断好坏"。可测量的指标是现成的：新增一个组件要改几处、依赖方向违规数、测试起跑成本。与十维架构分析对得上。
3. **AI 时代的框架。** 差异化选题：分层、命名、留痕这些约定，恰好是让 AI 能安全改代码的脚手架。
4. **版本与兼容。** `@renamed` 留痕是对读者负责，API 废弃策略是对调用方负责，一个主题的两面。
5. **安全。** 只能写成缺口分析或"规划中"——代码里确实没有，如实写反而有价值。

## 五、零散但值得写一段的

* `EventBus` 的低使用率。
* 序列化与线协议作为框架契约。
* 白盒热点与黑盒热点的取舍（`ServiceThread` 的 32 个子类压在基类协议上）。

这些缺口在理论上的位置，见[深入分析：框架是什么](what-is-framework.md)的四要素与成熟度四级。
