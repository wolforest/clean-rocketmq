# 工具层、Buffer 与依赖管理

> 框架设计系列 · 第 6 篇 · [目录](README.md)

> 工具层是框架里最容易膨胀的部分。对策：能力接口、正交小类、单一依赖入口、版本收进 BOM。

<img src="/docs/article/img/framework/utils-and-deps.png" alt="BOM 继承链与 wolf common 使用面统计、Buffer 案例示意" />

utils 没有架构评审，没有设计文档，谁都能往里加一个方法——所以它最容易长歪。这一篇讲 wolf 工具层的组织方式、一个诚实的未完成案例（Buffer），以及跨项目版本怎么不打架。

## 一、上游的教训：巨型 Util

RocketMQ 上游的 `MixAll` 什么都装：常量、属性解析、IP 工具、字符串工具。wolfmq 重命名它为 `MQConstants`（`@renamed from MixAll to MQConstants`），只留常量；工具则按用途拆成正交的小类。这不是审美问题：巨型 Util 意味着任何模块都可以依赖任何功能，依赖图很快变成网。

## 二、wolf 工具层的组织

wolf 的 `common` 模块把"能力"和"实现"分开组织：

**能力接口（`convention/`）**——用接口表达组件能做什么，实现类自己挑选实现哪些：

* `ability/`：9 个能力接口——`Callable`、`Countable`、`Destroyable`、`Executable`、`Flushable`、`Loadable`、`Recyclable`、`Retryable`、`Visitable`；
* `worker/`：角色接口（`Converter`、`Parser`、`Decorator`……），约定数据加工链上的角色；
* `pattern/`：`Builder`、`Factory`、`Pipeline`、`Strategy` 的骨架。

能力接口不是装饰。wolfmq 的定时轮三件套 `TimerLog`、`TimerWheel`、`DefaultTimer` 都 `implements Flushable`，刷盘调度器就能按能力而非具体类型调度它们。

**工具类（`util/`）**——按域分包的小类：`lang`（string/collection/number/bean）、`io`、`net`、`encrypt`、`hash`。每个类做一件事，没有 God class。

## 三、使用面：工具层是最大的 API 面

wolfmq 主代码五个模块里有 **263 个文件**引用 wolf common，分布：

| 引用 | 文件数 |
|---|---|
| `util.*` 工具类 | 155 |
| `convention.service`（Lifecycle/LifecycleManager） | 95 |
| `lang.concurrent`（ServiceThread/线程池/锁） | 59 |
| `convention.container`（ApplicationContext/EventBus） | 41 |
| `convention.ability|worker|pattern|format` | 5 |

工具类是使用最广的一层，也就是 API 面最大的一层——它的形状最需要设计，也最不值得频繁变动。

## 四、一个诚实的案例：Buffer 抽象先行，迁移未开始

wolf 有一套完整的 Buffer 抽象：`Buffer` / `BufferPool` 接口，四种实现——堆内 `HeapByteBuffer`、直接内存 `DirectByteBuffer`、`MemorySegment` 的 `SegmentBuffer`、netty 的 `ByteBufBuffer`，配套四个池。

**wolfmq 已提交代码里，这套抽象的引用数是 0。** 实际在用的是：

* netty `ByteBuf`：`MessageEncoder` 每线程一块复用的直接缓冲；
* 裸 `ByteBuffer`：mmap 文件的读写路径；
* 自研 `TransientPool`：mlock 锁页的直接内存池，作写缓存（RocketMQ `TransientStorePool` 的对应物）。

把这一段写进文章是有意的：**框架提供 ≠ 项目必须立刻用**。Buffer 迁移是真实规划过的工作，但存储引擎的四个外部边界（netty 编解码、RocksDB、文件通道、mmap）目前只能靠转换衔接，迁移的收益要压得过转换的成本，所以抽象先行、迁移待定。工具层的设计原则因此多一条：抽象可以先于实现存在，但不要在没有迁移计划时强行替换在用的东西。

## 五、版本从哪来：BOM 链

wolfmq 与 wolf 是两个独立仓库，版本却没有漂移，靠的是继承链：

* wolfmq 根 pom 继承 `cn.coderule:wolf-boot-parent:0.1.1`（wolf 仓库的 `boot/` 模块）；
* `boot/` 下 9 个 BOM 模块（maven / framework / middleware / db / dubbo / sdk / net / utils 依赖清单）统一管理版本；
* 所以 wolfmq 的模块 pom 里**没有版本号**，`common/pom.xml` 声明 `wolf-common` 依赖连版本都不写，由 BOM 的 `wolf-common.version` 给出。

代价是升级框架必须走 wolf 发版或本地 install；收益是几十个三方依赖在两个项目之间永远同版本，不存在"wolfmq 用了 Netty A、wolf 用了 Netty B"这类事故。

## 六、RocketMQ 对照

上游的工具与版本约束都在 `rocketmq-all` 根 pom 与 `common` 模块里自然生长：常量进 `MixAll`，版本靠根 pom 的 `dependencyManagement` 平铺。wolfmq 的差别不在"有没有"，在"谁来定形状"：能力接口 + 小工具类是设计出来的结构，BOM 链是跨仓库的版本契约。

## 系列

* 上一篇：[ServiceThread 与并发原语](concurrency-primitives.md)
* 下一篇（第三幕）：[模块结构与分层](layering.md)
