# wolf 的视角：底座

> 框架设计系列 · 第 13 篇 · [目录](README.md)

> 框架库的纪律是"只放每个项目都需要的"。生命周期、容器、并发原语、utils 进 wolf；MQ 语义一件不带。

第二幕从 wolfmq 的角度看了 wolf 提供什么。这一篇站到 wolf 自己的角度：作为框架库，它怎么决定收什么、拒什么。

<img src="/docs/article/img/framework/perspective-wolf.png" alt="wolf 的模块地图：common 工具箱、boot BOM、应用层积木都汇到 common" />

## 一、模块地图

wolf（`cn.coderule:wolf` 0.1.1）的模块分三类：

* **`common`** — 工具箱本体。包根 `cn.coderule.common` 下五个顶层包：`convention`（生命周期、容器、能力接口、模式骨架）、`lang`（并发、Buffer、类型）、`util`（正交小工具）、`sm`（状态机构建器）、`test`（计时与内存观测）；
* **`boot`** — 版本中枢。`wolf-boot-parent` 加 9 个 BOM 模块，wolfmq 的版本号全从这里来（第 6 篇）；
* **应用层积木** — `framework`（Spring 场景的 DDD 应用骨架）、`mqclient`（统一 MQ 客户端，vendor 化 kafka / rocketmq / rocketmq5）、`wolfid`（分布式 ID）、`httpclient`（vendor 化 netty / okhttp）、`starter/`（8 个 pom-only 启动器）、`ddd`（教学示例）。

依赖方向全部汇到 common：没有 common 之外的第二根支柱。

## 二、收什么：每个项目都需要的

wolfmq 的使用面就是答案（263 个文件）：`util` 155、`convention.service` 95、`lang.concurrent` 59、`convention.container` 41。这四类有一个共同点——**与 MQ 语义无关**：任何后台服务都需要启停顺序、可唤醒线程、线程池、字符串工具。这就是"进 wolf"的标准。

反过来，MQ 语义一件没进：CommitLog、ConsumeQueue、刷盘、分片都在 wolfmq 的 store 里。边界即纪律——框架库一旦开始装业务概念，就会变成"某个项目的前身"而不是"所有项目的底座"。

## 三、从哪里来：显式的血缘

wolf 的不少原语有上游出处：`ServiceThread` 与 RocketMQ 同源（rocketmq-wolf 的 `common/lang/thread` 演变而来），唤醒逻辑拆成独立的 `WakeupCoordinator`；`TransientStorePool` 的思路对应 wolfmq 的 `TransientPool`。沉淀的过程在 rocketmq-wolf 分支完成（第 2、15 篇），wolf 是它的成品形态。

## 四、抽象的代价：Buffer 案例

wolf 的 `Buffer` / `BufferPool` 有四种实现（堆内、直接内存、MemorySegment、ByteBuf），是框架里最"重"的抽象之一——而 wolfmq 已提交代码引用为 0。这提示框架库的两难：抽象要先行设计（等项目需要时已有成品），但没人用的抽象是负债（API 面要维护）。wolf 的选择是保留抽象、不强行推销；什么时候迁移由 wolfmq 按 ROI 决定（第 6 篇）。

## 五、RocketMQ 对照

上游的"公共能力"长在 `rocketmq-common` 里：`ServiceThread`、工具类与 MQ 常量同住一个 jar，别的项目要用就得连 MQ 语义一起拖走。wolf 的存在就是把"common"从项目里剥出来——发布为独立坐标（MIT，发到 Central），让"每个项目都需要的部分"有自己的一生。

## 系列

* 上一篇：[RPC 抽象](rpc-abstraction.md)
* 下一篇：[wolfmq 的视角：结构自由度](perspective-wolfmq.md)
