# 容器化（上）：Spring 容器——一条流水线，三级扩展点

> 框架设计系列 · 第 21 篇 · [目录](README.md)

> Spring 把容器化的四层做齐，靠的不是更多的类，而是一条固定的装配流水线，和流水线每一站上留出的扩展点；代价几乎都付在装配期，唯一每次调用都付费的是代理。

容器化的三篇从这一篇开始。RocketMQ 与 WolfMQ 各有一篇，讲的是没有容器、或者只用一层薄容器时，装配靠什么撑起来。那两篇里 Spring 都只占一段，这里把它展开：流水线分几站，扩展点插在哪一站，生命周期怎么停。RocketMQ 与 WolfMQ 留到最后一节做对照。

<img src="/docs/article/img/framework/spring-container.png" alt="Spring 容器的装配流水线、三级扩展点与关闭流水线" />

本文基线：Spring Framework 7.0.11，也就是 wolf 的 Spring Boot 4.1.3 对应的版本，数字取自本机 `.m2` 里的源码包；WolfMQ 854d7c25e，wolf b7d67397c，rocketmq-comment 29802331a。核对于 2026-12-19。

## 一、一万行买了什么

先看 Spring 在三个项目里的位置。

| 项目 | Spring 的足迹 |
|---|---|
| 上游 RocketMQ | 主代码里 `org.springframework` 的 import 是 0 |
| WolfMQ | pom 与源码都是 0，测试代码也是 0 |
| wolf | 主代码 30 个文件：`framework` 15、`common` 6、`wolfid` 5、`mqclient` 2、`httpclient` 2 |

wolf 的 30 个文件全在应用侧模块，用法是配置类装配：`@Configuration` 13 处、`@Bean` 6 处。它自己的 `convention/container/ApplicationContext` 没有一行 Spring。也就是说 wolf 里有两套容器并存：核心是手写的，应用侧用 Spring。

两套的规模差一个量级。Spring 容器的核心 12 个类一共 11017 行；wolf 的容器两个类 196 行，加上 `Lifecycle` 契约 38 行，共 234 行。这一万多行买了什么，就是这一篇要回答的问题。

衡量用的尺子是四层：① 登记与查找，② 生命周期策略，③ 装配，④ 作用域、代理与切面。WolfMQ 停在前两层；RocketMQ 前三层都有，全靠人手写。Spring 四层全占，而且每一层都留了插座。下面四节按骨架、流水线、扩展点、生命周期的顺序拆开看。

## 二、骨架：BeanFactory 与 ApplicationContext

**`BeanFactory` 是内核，只管 Bean**：定义、创建、获取。它的接口按"能做什么"切开：`ListableBeanFactory` 可枚举，`HierarchicalBeanFactory` 有父子容器，`AutowireCapableBeanFactory` 能自动装配，`ConfigurableBeanFactory` 可配置。实现类把这些接口都接上，分三层叠起来：

* `AbstractBeanFactory`，2131 行，管获取与作用域。
* `AbstractAutowireCapableBeanFactory`，2061 行，管创建与初始化。
* `DefaultListableBeanFactory`，2814 行，管 Bean 定义的登记与解析。

**`ApplicationContext` 是外壳**，拼在 `BeanFactory` 之上。它继承 `ListableBeanFactory` 与 `HierarchicalBeanFactory`，再加四个能力接口：`EnvironmentCapable`、`MessageSource`、`ApplicationEventPublisher`、`ResourcePatternResolver`。环境信息、国际化、事件发布、资源加载，都是这样拼上去的，没有一个塞进内核。壳本身是 `AbstractApplicationContext`，1667 行，管刷新与关闭。

最要紧的差别是 `BeanDefinition`。Spring 里装配是数据：作用域、依赖、初始化方法名都记在定义里，启动之前就能读取、能修改。WolfMQ 里装配是代码，`ComponentRegister` 那 166 行方法体就是全部元数据。后面的所有扩展点都建立在"装配是数据"这一条上：只有定义是数据，才谈得上改定义。

## 三、refresh()：装配流水线

`AbstractApplicationContext.refresh()` 主体 81 行，依次调 12 个方法，分前后两段。

**前半段改定义。** `prepareRefresh` 记下启动时间与状态，`obtainFreshBeanFactory` 建出工厂，`prepareBeanFactory` 配上标准上下文特性，`postProcessBeanFactory` 留给子类改工厂，`invokeBeanFactoryPostProcessors` 让后处理器修改 Bean 定义，`registerBeanPostProcessors` 登记实例级钩子。

**后半段造实例。** `initMessageSource`、`initApplicationEventMulticaster`、`onRefresh`、`registerListeners` 备好消息源、事件多播器与监听器，`finishBeanFactoryInitialization` 把所有单例一次造完，`finishRefresh` 收尾并启动生命周期。

三处值得细看。

**单例在倒数第二步一次造完。** `finishBeanFactoryInitialization` 只做一件事：`beanFactory.preInstantiateSingletons()`，对每个单例定义调一次 `getBean`。此后容器里都是现成的对象，不再有创建动作。WolfMQ 的注册全部发生在构造与初始化阶段，start 期间零注册，是同一个形态：容器启动之后是静态的。

**生命周期在最后一步才接管。** `finishRefresh` 里先 `initLifecycleProcessor`，再调它的 `onRefresh()`。容器也是先造完一切，再去启动组件，和 WolfMQ 里 `Store.start()` 调 `componentManager.start()` 是同一步。

**关闭也是一条流水线。** `doClose()` 四步：发布 `ContextClosedEvent`，停生命周期（`lifecycleProcessor.onClose()`），销毁单例（`destroyBeans()`），关闭工厂（`closeBeanFactory()`）。关闭钩子由容器自己注册，`Runtime.getRuntime().addShutdownHook`。WolfMQ 的三个节点各自注册钩子（`Store.java:85`、`Broker.java:96`、`Registry.java:82`），钩子里调节点的 `shutdown()`。注册这件事一样，差别是 Spring 把关闭拆成了有先后的四步。

## 四、三级扩展点

`doCreateBean` 93 行，依次做五件事：实例化，暴露早期引用，属性填充，初始化，登记销毁回调。其中 `initializeBean` 只有 26 行，顺序写死：

1. `invokeAwareMethods`：回调 `BeanNameAware`、`BeanClassLoaderAware`、`BeanFactoryAware`。`ApplicationContextAware` 不在这一步，由下一站的一个后处理器代劳。
2. 初始化前处理：所有 `BeanPostProcessor` 的 `postProcessBeforeInitialization`。
3. `invokeInitMethods`：`afterPropertiesSet`，然后是自定义的 init-method。
4. 初始化后处理：所有 `BeanPostProcessor` 的 `postProcessAfterInitialization`。

第 2、4 两步就是插座。加上流水线上的另外两站，扩展点一共三级：

| 级别 | 作用对象 | 插在哪一站 | 代表 |
|---|---|---|---|
| 元数据级 | Bean 定义 | `invokeBeanFactoryPostProcessors` | `BeanFactoryPostProcessor`、`ConfigurationClassPostProcessor` |
| 实例级 | Bean 实例 | 创建与初始化的每一站 | `BeanPostProcessor`：`@Autowired` 填充、`@PostConstruct`、AOP 代理 |
| 容器级 | 容器行为 | 单例造完之后 | `Lifecycle`、事件监听、`Scope` |

注解驱动的容器默认登记五个基础件，每一级都有。`ConfigurationClassPostProcessor` 解析 `@Configuration`，属于元数据级。`AutowiredAnnotationBeanPostProcessor` 处理 `@Autowired`，`CommonAnnotationBeanPostProcessor` 处理 `@PostConstruct` 与 `@PreDestroy`，属于实例级。`EventListenerMethodProcessor` 与 `DefaultEventListenerFactory` 把 `@EventListener` 方法包成监听器，属于容器级。

**第四层不是新机制。** 三个最常被当作 Spring 特色的东西，都是长在这些插座上的：

* AOP。`AbstractAutoProxyCreator` 是一个 `SmartInstantiationAwareBeanPostProcessor`，在"初始化后处理"那一站调 `wrapIfNecessary`，把原对象换成代理再返回。装配代码不用改，调用方拿到的就是代理。代理的实现只有两种：JDK 动态代理（`JdkDynamicAopProxy`）和 CGLIB（`ObjenesisCglibAopProxy`）。
* 事件。容器持有一个 `ApplicationEventMulticaster`。默认的 `SimpleApplicationEventMulticaster` 同步调用监听器，设了 executor 才异步；设了 `ErrorHandler` 时，监听器抛出的异常由它接住，不会传回发布者。
* 作用域。`Scope` 是一个接口，用 `ConfigurableBeanFactory.registerScope` 登记。`singleton` 与 `prototype` 内置；`request`、`session`、`application` 由 spring-web 的 `WebApplicationContextUtils` 登记。同一个接口，Web 容器只是多插了三个。

WolfMQ 的 `EventBus` 占的就是容器级这一格，而且是空的：机制进了容器，主代码里只有 broker 的 `ReviveBootstrap` 一处取用。

## 五、生命周期与依赖解耦

**Spring 的 `Lifecycle` 只有三个方法**：`start`、`stop`、`isRunning`。`SmartLifecycle` 再加六个默认方法：`getPhase`、`isAutoStartup`、`isPauseable`、`stop(Runnable)`、`pause(Runnable)`、`restart`。管它们的是 `DefaultLifecycleProcessor`，786 行，做三件事。

* **分组。** 按 `getPhase()` 把所有 Lifecycle Bean 装进组。启动用升序的 `TreeMap`，停止用 `Comparator.reverseOrder()`。
* **依赖先停。** 停一个 Bean 之前，先递归停掉依赖它的 Bean（`getDependentBeans`）。
* **按组等待，有超时。** `SmartLifecycle` 的 `stop(Runnable)` 是异步的。处理器用一个 `CountDownLatch` 等整组回调，每组默认等 10 秒（`timeoutPerShutdownPhase`）；超时只记一条日志，继续停下一组。

对照 wolf 的 `LifecycleManager`：一个列表，正序启动，逆序关闭，四个阶段都是遇异常直接抛出，排在后面的组件不再处理，也没有超时。Spring 多出来的三样——分组、依赖顺序、超时——正是第 4 篇挂着的"待讨论"。

**依赖解耦：注入式。** Spring 组件的依赖写在构造函数或字段上，容器创建时填进去。组件不需要认识容器，依赖对读代码的人可见。WolfMQ 的 Bootstrap 是查找式，store 主代码 64 处 `getBean`，靠"其中 63 处都在 Bootstrap 里"的位置纪律守着。

**循环依赖。** 注入式会撞上循环：A 等 B，B 等 A。Spring 的解法是三级缓存：创建中的 Bean 先往 `singletonFactories` 放一个工厂，对方来要时提前拿到早期引用。Framework 层默认允许（`allowCircularReferences` 为 `true`），Spring Boot 默认关闭（`spring.main.allow-circular-references` 默认 `false`），要用得显式打开。WolfMQ 只有 1 处同类问题：`StoreRegister` 需要还没登记好的 `TopicService`，用 `Supplier` 把查找推迟到使用时。一处特例一行代码，一个通用机制是三个缓存。

## 六、性能：代价都在装配期

容器重不重，要看开销落在哪条路径上。Spring 容器的开销按发生时机分三类。

* **只在创建时发生一次：反射。** 实例化走 `BeanUtils.instantiateClass`，`@Autowired` 是 `field.set`，`@PostConstruct` 是 `method.invoke`。作用域为单例的 Bean 只创建一次，这笔开销在启动期付清。
* **只在查找时发生：缓存读。** `doGetBean` 的第一句是 `getSingleton(beanName)`，一级缓存 `singletonObjects` 命中就直接返回。而注入进来的字段就是普通引用，业务代码运行时不需要再查找。
* **每次调用都发生：代理。** 经过 AOP 的 Bean，每次方法调用都走一遍拦截器链，链的末端是 `Method.invoke`（`AopUtils.invokeJoinpointUsingReflection`）。这是容器机制里唯一让调用方不知不觉就进入运行期热路径的一种：事件发布也是运行期动作，但它是显式调用。

所以"Spring 重"要拆开看：重在启动，不在稳态；除非热路径上每次都查找，或者经过了代理。RocketMQ 与 WolfMQ 的选择是把容器整个挡在消息路径之外。它们和 Spring 应用的稳态是同一种形态，差别只在装配期拿什么换：Spring 用反射换来"装配即数据"，RocketMQ 用字段，WolfMQ 用手写代码。

## 七、RocketMQ 对照

| 维度 | Spring | RocketMQ（`BrokerController`） | WolfMQ |
|---|---|---|---|
| 装配形态 | 定义是数据（`BeanDefinition`） | 字段就是登记表 | `ComponentRegister` 里的代码 |
| 依赖怎么给 | 注入 | 处理器回调它拿依赖 | 查找，集中在 Bootstrap |
| 生命周期 | 按 phase 分组，降序停，每组超时 | `shutdownBasicService()` 手写 281 行 | `LifecycleManager` 一个列表，逆序关，无超时 |
| 事件 | 多播器，可异步，有 `ErrorHandler` | 没有应用级事件机制 | `EventBus`，主代码 1 处取用 |
| 扩展点 | 三级 | hook 与 processor 列表 | 契约接口加命名空间 |
| 容器规模 | 核心 12 个类 11017 行 | 一个 2997 行的类 | 两个类 196 行 |

**能带走的三样。**

1. **分组、逆序与超时。** `LifecycleManager` 不必做成 786 行，但"按组等待、超时继续"值得补：一个组件关得慢，不该让排在后面的组件失去关闭的机会。
2. **把装配从方法体提成一份数据。** 不必上 `BeanDefinition` 全套。`ComponentRegister` 的四段调用顺序已经是一份清单，差的只是让它可读、可校验。
3. **事件多播的错误处理。** `EventBus` 接线之前，先定好一个监听器出错时怎么办。

**带不走的一样。** `BeanDefinition` 元数据体系和 AOP。WolfMQ 的容器只有三个节点在用，消息路径上又不进代理，一万行买不回来。Spring 的那一万行服务于一个前提：装配要被第三方扩展，Bean 的来源要在启动前改写。没有这个前提，两个类就够。

## 系列

* 上一篇：[注册中心与主从](registry-and-ha.md)
* 下一篇：[容器化（中）：RocketMQ——手写的容器](containerization-rocketmq.md)
