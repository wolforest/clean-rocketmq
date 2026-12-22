# 容器化（下）：WolfMQ——容器做薄，装配做实

> 框架设计系列 · 第 23 篇 · [目录](README.md)

> wolfmq 把容器压成两个不到 200 行的类：登记查找归 `ApplicationContext`，顺序启停归 `LifecycleManager`；装配不进容器，是 `ComponentRegister` 里的一段显式代码。容器不施魔法，查找式装配的代价用位置纪律来守。

<img src="/docs/article/img/framework/containerization-wolfmq.png" alt="WolfMQ 的薄容器与显式装配" />

## 一、上篇留下的三笔债

手写容器的账单有三笔：顺序靠人记（281 行的 `shutdownBasicService`）、耦合靠引用（25 个处理器文件 24 个指向 `BrokerController`）、装配靠读懂（initialize 链）。wolfmq 没有引入 Spring，它的答案是：把容器缩小到刚好接管第一笔，把后两笔变成看得见的代码。

## 二、容器：两个小类

wolf（0.1.1）里，容器只有两件：

* **`ApplicationContext`，140 行。** `register` / `registerAll` / `getBean` / `merge`，外加命名空间。底层是一个 `ConcurrentMap<String, Set<Object>>`，按类名做 key。没有注解扫描，没有反射注入。
* **`LifecycleManager`，56 行。** 一个 `List<Lifecycle>`：start 正序 `forEach`，shutdown 逆序 for 循环。第 4 篇说的"注册顺序即启停顺序"，就是这两段循环。`Lifecycle` 本体 38 行、7 个状态。

四层里它只占前两层。第三层装配明确不做，第四层作用域代理完全没有。容器的全部行为十分钟可以读完——这是"做薄"的度量。

## 三、装配：ComponentRegister 与三层生命周期

装配是 wolfmq 自己的代码：

* 三份 `ComponentRegister`：store 166 行、broker 136 行、registry 65 行。store 的一份按 lib → infra → domain → server 分四段，注册顺序就是层次顺序。
* **Bootstrap 是子域装配根，兼生命周期代理。** `CommitLogBootstrap` 的 initialize 里查配置、构造 facade 与 manager、登记进容器；start 与 shutdown 各只有一行，转交给 `logManager`。生命周期实际三层：节点的 `LifecycleManager` → 子域的 Bootstrap → 域内的 Manager——与 Tomcat 的容器级联是同一个思路。store 主代码有 31 个类实现 `Lifecycle`。
* **契约单独登记。** 6 个契约类型——`CommitLogStore`、`MQStore`、`TopicStore`、`SubscriptionStore`、`ConsumeOffsetStore`、`TimerStore`——注册进 API 命名空间，内部实现留在默认命名空间；监控上下文走 MONITOR 命名空间（`ContextInitializer` 的 merge）。对外契约与内部对象在登记处就分开，这是 `ApplicationContext` 里唯一的额外机制。

## 四、依赖解耦：查找的边界

查找式装配（Fowler 说的 Service Locator）的代价，wolfmq 用三条纪律守：

* **位置纪律。** store 主代码 `getBean` 64 处、分布在 13 个文件，其中 63 处在 Bootstrap 类里；唯一例外是节点入口 `Store.java`，拿一份 `StoreConfig`。容器依赖被压在装配层——不靠机制靠约定，守护在进行中（`test/architecture` 的 ArchUnit 规则未提交）。
* **能直接引用的直接引用。** 构造函数里能 new 的 new，顺序与依赖都写在代码里。`StoreRegister` 需要还没登记好的 `TopicService`，用一处 Supplier 把查找推迟到使用时（`() -> context.getBean(...)`）——全仓唯一一处。
* **契约先行。** broker 侧每个 Store 接口有 Embed 与 Remote 两套实现（第 8 篇），与 proxy 双模是同一招：接口先行，装配选择。

容器的另一面也如实记着：`EventBus` 在 store 被创建并放进容器，主代码里只有 broker 的 `ReviveBootstrap` 取用——容器只解决"放哪、取谁"，不解决"该不该有"。

## 五、性能平衡：容器不进消息路径

* 查找发生在装配期。`CommitLogBootstrap` 里 `getBean(QueueProgress.class)`、`getBean(StoreConfig.class)` 拿齐依赖，构造工厂、登记完事；之后消息路径上的 insert 是字段直引。容器调用的量级是"启动一次几十次"，不是"每条消息一次"。
* 与上游对照：消息路径上两者相同——都是直接引用。差别全在装配期是否集中：上游散在一个 2997 行的类里，wolfmq 分散到每层一份一百多行的装配代码。
* 装配错误都在启动时才暴露——这是查找式的固有代价。broker 曾一次查出 8 处装配缺陷（第 4 篇的容器契约笔记），全部在启动期，无一进消息路径。

## 六、RocketMQ 对照

| 维度 | BrokerController | wolfmq |
|---|---|---|
| 登记与查找 | 字段表 | `ApplicationContext` + 命名空间 |
| 生命周期 | 手写 281 行逆序表 | `LifecycleManager` 两段循环 |
| 装配 | initialize 链 | `ComponentRegister` 显式代码 |
| 依赖可见性 | 24/25 处理器引用它 | getBean 集中在 Bootstrap（63/64） |
| 双形态 | proxy 双模（ServiceManager） | Embed 与 Remote |
| 热路径 | 字段直引 | 字段直引 |

两边的热路径是同一种东西，差别全部发生在启动期。容器化的分歧不在"要不要容器"，在"容器之外的事放在哪"：上游放进了编排者，wolfmq 放进了装配代码。

## 系列

* 上一篇：[容器化（中）：RocketMQ——手写的容器](containerization-rocketmq.md)
* 回到：[目录](README.md)
