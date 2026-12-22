# 深入分析：框架是什么？

> 框架设计系列 · 工作笔记 · 2026-12-15 · [目录](../README.md) · [头脑风暴](framework-contents.md) · 浅版见[第 1 篇](../what-is-framework.md)

> 框架是把一族问题里反复出现的设计决策冻结成骨架、把允许变化的地方声明成热点、并用约定和守护让后来者自然落在正确位置上的那层软件。

第 1 篇给了一个工作定义：框架是让业务代码保持简洁可维护的那一层。这一篇往下挖——本体、运行方式、与相邻概念的边界、价值与代价——最后落成一个可以用来判断的定义。

<img src="/docs/article/img/framework/framework-anatomy.png" alt="框架的四要素与成熟度四级" />

## 一、两个经典定义，各说了一半

* 1988 年，Johnson 与 Foote 在《Designing Reusable Classes》里写：框架是"一组体现了一族相关问题的抽象设计的类"。
* 1997 年，Fayad 与 Schmidt 在 CACM 上写：框架是一个可复用的"半成品"应用，可以被特化成定制应用；它运行时的特点是控制反转，也就是好莱坞原则——别打电话给我们，我们会打给你。

两个定义恰好互补：

* Johnson 与 Foote 说的是**静态的一半**——框架承载的是设计，是一族问题的抽象。
* Fayad 与 Schmidt 说的是**动态的一半**——框架握着控制流，应用只负责被调用。

这句话值得拆开——两个短语各管一半。

**"半成品应用"——说它是什么。** 不是库（给你工具，被你调用），也不是完整应用（拿来就跑），而是中间形态：应用该有的结构——控制流、时序、装配、约定——框架已经写完，关键决策留空。"特化"就是填空：`Lifecycle` 的钩子、`ServiceThread` 的循环体、`CommitHandler` 的实现，全是留空处，填上哪套，就得到哪个定制应用。"半成品"不是缺陷描述，留空是设计意图，不是没做完。

**"控制反转"——说它怎么跑。** 运行时的签名：控制流在框架手里，应用代码只在被回调时执行。它也是框架与库的分界线：调用方向——库被你调用，框架调你（第四节细说）。范围还要注意：反转发生在框架与扩展点之间，不在入口；`Store.main` 自己调 `start()` 并不破坏这条定义，反转在下一层，第三节展开。

两面合起来是一个粗判据：**结构上有留空的骨架可填，运行时是它在调你**。只满足前一条的东西更像工具箱——零件齐全、任你取用，控制流还在你手里。

还有一对现成的词可以借用。Wolfgang Pree 把框架里固定不变的部分叫**冻结点**，把刻意留出的可变部分叫**热点**。半成品里留空的关键决策，就是热点；系列第 9、16 篇说的"接缝"，也是它。

经典定义回答了"是什么"和"怎么运作"，没有回答"靠什么成立"和"怎么判断到不到得了框架的级别"。这是下面几节要做的事。

## 二、本体：框架的单位是决策，不是类

按类数和行数衡量一个框架，会数错。wolfmq 里"注册顺序即启停顺序"是**一个**设计决策，却落在三个类上：`Lifecycle` 声明钩子，`LifecycleManager` 按序执行、逆序关闭，`ComponentRegister` 把顺序写出来。反过来看上游的 `BrokerController`，约 3000 行，里面冻结的决策却数不清——因为它没有把决策和实现分开。

所以框架的本体是两组东西。

**冻结点：每次都一样的决策。**

* wolf：`Lifecycle` 的四个钩子、`LifecycleManager` 的顺序与逆序、`ServiceThread` 的启停与等待协议。
* wolfmq 内部框架：`ComponentRegister` 的注册顺序、api / infra / domain / server 的依赖方向、Embed 与 Remote 共用的契约。

**热点：声明为"可以不同"的地方。**

* wolf：四个生命周期钩子，由 `LifecycleManager` 调用；`getServiceName()` 与 `run()`，由 `ServiceThread` 启动的线程调用；`postAwait()` 与 `onWaitEnd()`，由等待逻辑调用。另有九个能力接口和 Builder / Factory / Pipeline / Strategy 四套模式骨架提供了可选契约——wolf 自身并不回调它们，wolfmq 里 `TimerLog` 实现 `Flushable` 是应用代码之间的约定。
* wolfmq 内部框架：`CommitHandler`（五个实现）、`FlushManager`（Default / Empty / Sync，外加测试注入）、四类可插拔后端、`CommitLogLock`（两种）、`Tracer`（三种）、`Exchange`（四种）、`RpcProcessor` / `RpcHook` / `RpcListener`。

### 问题族划定边界

Johnson 与 Foote 定义里的"一族相关问题"，就是框架边界的依据。wolf 的问题族是"后台服务"：任何长期运行、带组件、带线程、带缓冲的服务，都需要启停顺序和可唤醒的线程，所以这些进 wolf；CommitLog 不是每个后台服务都有的，所以它不进。wolfmq 内部框架的问题族是"消息队列的节点"，分发处理器和刷盘策略因此是它的热点。第 13 篇问的"收什么、拒什么"，答案就是问题族。

### 白盒与黑盒

Fayad 与 Schmidt 把框架分两种：白盒靠继承和动态绑定扩展，黑盒靠接口和组合扩展，并直言黑盒通常更容易使用和扩展。wolfmq 两种都有。

* `ServiceThread` 是白盒热点：32 个子类继承它，循环体由子类写。代价是基类协议成了最贵的 API——改一个钩子签名，32 个子类一起受影响。
* `CommitHandler`、`FlushManager`、`CommitLogLock` 是黑盒热点：接口加注入，框架不认识具体类。测试能注入自己的刷盘策略，靠的正是黑盒。

设计含义两条：热点尽量做成黑盒；非得用白盒时，把钩子签名当公共 API 对待。

### 声明了却没人接的热点

热点有成本：每声明一个，就多一个要维护的接口。所以要区分两种空热点——**预留**（有明确计划）和**投机**（为还没出现的变化付利息）。`DecodeService` 与 `DispatchService` 是已提交的空壳，`ConsumeQueueFactory` 固定返回文件实现，它们属于哪一种，取决于后续是否真的接线。第 9 篇如实记成了"接缝有了、门未开"。

## 三、运行方式：控制反转是层间的相对关系

控制反转是框架区别于库的特征——由框架决定调用哪些应用特定的方法，而不是反过来。但 wolfmq 的入口看起来是应用在调用框架：

```java
static void main(String[] args) throws Exception {
    Store store = new Store(args);
    store.addShutdownHook();
    store.initialize();
    store.start();
}
```

`main` 自己 new、自己调 `start()`，没有容器来启动它。控制反转发生在下一层：`Store.start()` 调 `componentManager.start()`，`LifecycleManager` 转头逐个调用每个组件的 `start()`——对组件来说，是框架在调它们。

所以"是不是框架"不取决于入口怎么写，取决于**有没有一层握着控制流并回调业务代码**。控制反转是框架与其扩展点之间的关系，不是框架与应用入口之间的关系。

握住控制流换来三件事。

* **时序集中。** 启停顺序只在注册处写一次。上游的对照是 281 行、55 次关闭调用的 `shutdownBasicService()`，顺序靠人记。
* **横切有挂载点。** `LifecycleManager` 在所有组件前后都有位置可以做事，gRPC 的拦截器链同理——埋点、超时、审计这类能力不必散进业务代码。
* **可替换。** 框架不认识具体类，只认识钩子。Mock 能工作、Embed 与 Remote 能互换，都是因为这一点。

代价同样明确：**控制流不可见。** 读代码的人从 `main` 往下看不到完整的调用链，必须先懂框架的协议。这是"框架税"的主要来源，也是约定和位置感值钱的原因——它们是给看不见的控制流补的路标。

### 上游：一个意外的框架

用这个标准看，上游的 `BrokerController` 是一个"意外的框架"：它握着控制流，初始化与关闭都由它编排；处理器通过回调它拿依赖——25 个处理器文件里有 24 个引用了它。它有控制反转之实，却没有把冻结点显式化，也没有把可变性声明成热点。wolfmq 的 server 层对节点入口类的引用是 0。差别不在有没有框架，在框架有没有形状。

## 四、边界：框架与它的邻居们

**框架与库。** 判断标准是调用方向：库提供能力、应用握控制流；框架握控制流、应用填热点。按这个标准，一个"框架库"内部也混着两种东西——wolf 里 `Lifecycle`、`ServiceThread`、`Pipeline` 是框架件，它们回调业务代码；`util` 下的工具类是库件，被业务代码调用。Buffer 是框架里的库件，而且目前是零引用的库件。

**框架与架构。** 架构是决策的陈述：四层、依赖方向、注册顺序。框架是决策的执行：契约住 common、`ComponentRegister` 把顺序写出来、import 规则守方向。架构画在图上，框架长在代码里。没有执行机制的架构只是愿望——wolfmq 的 domain → server 有 4 处反向引用，而 `test/architecture` 是空的。

**框架与模式。** Fayad 与 Schmidt 的一句话把关系说透了：框架可以被看作面向特定应用领域的"一族设计模式的具体化"。模式是说明书，框架是成品。wolfmq 的每个热点背后都有一个模式：`LifecycleManager` 是模板方法，`CommitLogLock` 是策略，分发到多个 `CommitHandler` 是观察者式的多路分发，gRPC 拦截器链是责任链，可插拔后端是工厂。

**框架与约定。** 约定是不执行代码的框架要素：后缀词表、`@renamed` 留痕、包名即层次。它约束的是写代码的人，不是编译器。把它算作框架要素，是因为它承担的功能和骨架一样——给位置感——只是作用对象不同。

放进你的知识分类里看。原则是线，模式是圆，框架则是把原则和模式落到某个问题族上的成品形态——它不是第五类知识，是前几类的应用结果。这一句是本文的归纳，不是定论。

## 五、四要素：把六个要素重排

把上面几节合起来，框架由四种东西构成。

| 要素 | 是什么 | 是否执行代码 | wolfmq 里的样子 |
|---|---|---|---|
| 骨架 | 冻结点：每次都一样的决策 | 是 | `Lifecycle` 协议、注册顺序、依赖方向 |
| 热点 | 声明为可变的接缝 | 是 | `CommitHandler`、`FlushManager`、四类后端 |
| 约定 | 给位置感的不成文法 | 否 | 后缀词表、`@renamed`、包名即层次 |
| 守护 | 让约定有牙的机制 | 是 | 架构测试、静态检查（待建） |

书目录里的六个要素可以一一放进来。版本与依赖管理保证冻结点只有一个版本，归骨架；utils 是骨架的工具面；领域层抽象是热点，因为契约就是接缝；代码规则约束是约定；测试支撑一半是守护、一半让热点可测；RPC 抽象既是骨架（网络层）也是热点（处理器）。

### 来源与对应物

四件东西是两对：骨架与热点是本体的一对——不变与变化；约定与守护是约束的一对——声明与执行。每件都有来处。

**骨架与热点**出自 Pree 的冻结点与热点。再往前追，Johnson 与 Foote 的"抽象设计"就是骨架的雏形——框架承载设计，设计冻结成骨架。原则层的热点是开闭原则：对扩展开放、对修改关闭，热点就是"扩展开放"的物理落点；第四节列的模式（模板方法、策略、责任链）是热点在实现层的样子。白盒与黑盒的分法出自 Fayad 与 Schmidt，见第二节。

**约定**的主流说法来自 Rails 的约定优于配置：给合理默认值，留可逃逸口。它为什么值钱，有个更直观的讲法——让放错位置的代码看起来就错。后缀词表和包名即层次干的就是这件事。弱点也明摆着：约定不执行代码，约束的是人不是编译器。

**守护**是本文的归纳，但有现成的理论落点：fitness function，把架构约束写成可自动执行的测试（《Building Evolutionary Architectures》，2017）。工具形态是 ArchUnit 这类架构测试库；wolfmq 里对应的空位，就是空着的 `test/architecture`。

四要素缺一个，各有一种病。缺骨架，时序回到手工编排，上游的 `BrokerController` 就是这样；缺热点，改一处动全身；缺约定，机制都在但位置不可预测；缺守护，约定慢慢烂掉。

## 六、成熟度：有件、有形、有约、有守

框架不是一个名词，是一种完成度。按四要素的到位程度分四级，这是本文的归纳。

| 级别 | 含义 | 谁在这里 |
|---|---|---|
| 有件 | 零件都在，骨架藏在实现里 | 上游 RocketMQ：`ServiceThread`、hook、`TransientStorePool` 都有，但没有形状 |
| 有形 | 骨架可见，分层与契约有位置 | rocketmq-wolf 的四层；wolfmq 的四层加 common 契约 |
| 有约 | 约定成文，位置可预测 | wolf 与 wolfmq：`@renamed`、后缀词表、配置按领域聚合 |
| 有守 | 约定被执行，违规被拦住 | 尚未到达 |

rocketmq-wolf 介于有形与有约之间：它有改名留痕（42 个文件带 `@renamed`），但约定成文的程度不及 wolfmq。

wolfmq 停在第三级，证据是三件事：`test/architecture` 没有测试源码；domain → server 的 4 处反向 import 没有任何机制拦；`EventBus` 被 store 创建并放进容器，却没有进 `LifecycleManager`，store 的主代码里也没有任何地方取用，全仓只有 broker 的 `ReviveBootstrap` 从容器里拿了它——提供了一个几乎没人走的机制。

这个分级的用处，是把"有没有框架"换成一个能回答的问题："到第几级了。"它也给出改进的顺序：先有形、再有约、最后有守——没有约定可守的守护，是空的。

## 七、价值与代价：框架的经济账

框架的收益有两种，常被混为一谈。

* **复用收益。** 一个决策被用 n 次，每次省下重新设计的时间。它需要 n 大于 1。wolf-common 的消费者，在 wolf 仓库内有 framework、mqclient、wolfid、httpclient、ddd，再加上 wolfmq，复用是真的。Buffer 的 n 是 0，所以它现在只有成本。
* **约束收益。** 边界强迫分层：就算只有一个消费者，"MQ 语义不许进 wolf"这条线也在逼 wolfmq 把通用件和领域件分开。n 等于 1 时框架依然成立，靠的是这一条。

成本有四项：抽象成本（设计热点）、学习成本（控制流不可见）、演进成本（热点签名就是公共 API，`ServiceThread` 的 32 个子类都压在上面）、预留成本（空壳热点）。

粗略地说：框架净值 ≈ 决策被复用的次数 × 每次省下的设计成本 − 抽象与维护成本。n 等于 1 的时候，净值依赖约束收益，框架是一个对未来的赌注。Fayad 与 Schmidt 的提醒正在这里：框架的核心设计原则与模式必须自底向上被发现。先在真实应用里把决策磨出来，再沉淀。读懂 → 重构 → 沉淀 → 重写这条线，就是这个顺序。

什么时候不该做框架：只有一个消费者，并且看不到第二个；变化点一次都没真正出现过，那是投机热点；团队没有手段守住约定——没有守护的约定比没有约定更危险，因为它给人虚假的确定感。

## 八、三种时间：过去、现在、未来

同一个框架件，可以在三个时间方向上成立。

* **对过去，是沉淀。** 把做过的决策固化，`@renamed` 是沉淀的留痕。
* **对现在，是约束。** 依赖方向、注册顺序、异常约定，管着今天的代码往哪放。
* **对未来，是预留。** 热点与可插拔后端，给还没到的变化留门。

三者的成本分别是已付、正在付、预付。判断一个框架件合不合理，问它在哪个时间上成立：`Lifecycle` 三个方向都成立；Buffer 目前只在未来成立，是预留；`EventBus` 现在只在名义上成立，机制在，没人受它约束。只在未来成立的件越多，框架债务越重。

它也解释了 README 那句话。简洁，是冻结点少而硬；可维护，是热点清晰、约定有守。"如何持续保持代码的简洁与可维护"之所以难，是因为它要求在三个时间方向上同时做对。

## 九、收束：一个可操作的定义

回到开头那句：

> 框架是把一族问题里反复出现的设计决策冻结成骨架、把允许变化的地方声明成热点、并用约定和守护让后来者自然落在正确位置上的那层软件。

拿它判断一个东西是不是框架、到了第几级，问四个问题。

1. 有没有一层握着控制流并回调业务代码？
2. 冻结点是否可见、是否少而硬？
3. 可变性是否被声明成热点，而不是散落成条件分支？
4. 约定是否成文、是否有东西在守？

前两问回答"是不是"，后两问回答"到第几级"。

## 参考

* Ralph E. Johnson, Brian Foote. [Designing Reusable Classes](https://www.laputan.org/drc.html). Journal of Object-Oriented Programming, 1(2), 1988.
* Mohamed E. Fayad, Douglas C. Schmidt. [Object-Oriented Application Frameworks](https://dl.acm.org/doi/10.1145/262793.262798). Communications of the ACM, 40(10), 1997。[作者自存全文](https://www.dre.vanderbilt.edu/~schmidt/CACM-frameworks.html)。
* Wolfgang Pree. [Design Patterns for Object-Oriented Software Development](https://dl.acm.org/doi/10.5555/189440). ACM Press / Addison-Wesley, 1995.（冻结点与热点的出处；书名、ISBN 与年份经 ACM 目录核对，原书未逐字读）
* Erich Gamma, Richard Helm, Ralph Johnson, John Vlissides. Design Patterns: Elements of Reusable Object-Oriented Software. Addison-Wesley, 1994.（模板方法）
* Bertrand Meyer. Object-Oriented Software Construction. Prentice Hall, 1988.（开闭原则）
* Neal Ford, Rebecca Parsons, Patrick Kua. [Building Evolutionary Architectures](https://evolutionaryarchitecture.com). O'Reilly, 2017.（fitness function）
* David Heinemeier Hansson. [The Rails Doctrine](https://rubyonrails.org/doctrine).（约定优于配置）
* Joel Spolsky. [Making Wrong Code Look Wrong](https://www.joelonsoftware.com/2005/05/11/making-wrong-code-look-wrong/). 2005.（让放错位置的代码看起来就错）

文中代码事实的基线：wolfmq afab80067；rocketmq-comment 29802331a。四要素、成熟度四级、三种时间是本文的归纳。
