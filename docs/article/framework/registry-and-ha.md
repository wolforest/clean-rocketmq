# 注册中心与主从

> 框架设计系列 · 第 20 篇 · [目录](README.md)

> 注册中心无状态、组件化；Store 是注册的主体。

横切最后一篇回到部署侧：三个节点怎么互相认识、store 怎么高可用。这也是装配模式（第 4 篇）在集群层的延伸。

<img src="/docs/article/img/framework/registry-and-ha.png" alt="注册流程与主从同步结构" />

## 一、registry：无状态，组件化

`Registry` 与 store / broker 用同一套 `Lifecycle` + `ComponentRegister` 装配（第 3 篇）：线程池工厂 → HaClient → Property / KV / Store / Broker 四个 domain 域 → RPC。路由模型是写锁保护的 `Route`（分组表、地址表、健康信息），心跳过期由 `IdleScanner` 定时扫描（默认 120 秒超时，关通道、异步注销）。无状态意味着 registry 本身可以水平起多个。

## 二、注册主体是 Store

有意思的分工：**向 registry 注册的是 store 进程，不是 broker**。`StoreRegister`（store/server/bootstrap）把 `StoreInfo`（cluster / group / 地址 / HA 地址 / 心跳超时 / Topic 表）上报，并回填注册结果里的 master 与 HA 地址；心跳走 `storeHeartbeat`。broker 侧的 `BrokerRegister` 存在但 `register()` 没有调用点——生产者的消息路由、消费者的队列定位都以 store 注册的信息为准。

带锁保护：注册、注销、心跳共用一把 `ReentrantLock`（tryLock 3 秒），避免并发注册踩踏。

## 三、HA 原型

store 的主从同步已提交（`store/server/ha/`，35 个文件）：master 侧 `CommitLogSynchronizer` / `CommitLogTransfer` / `SlaveOffsetReceiver` 与原生 socket 服务（`AbstractAcceptService`，不走 netty——RocketMQ 式 HA 端口思路），slave 侧 `DefaultHAClient` + `CommitLogReceiver` + 偏移上报，加上 `FlowMonitor` / `StateMonitor`。写路径的衔接点是 `CommitLogSynchronizer`——写入完成要过同步计数（第 5 篇的等待唤醒原语在这里复用）。根 README 的进度标注是"已部分完成"，如实沿用。

## 四、RocketMQ 对照

上游 Broker 向 NameServer 注册——broker 是集群的主体。wolfmq 把注册主体下放给 store（broker 不注册），配合 store 独立进程的定位（第 3 篇）：集群视角里，"存储节点"才是一等公民，broker 是 store 之上的业务进程。这是存算分离在集群层的表达。

## 系列

* 上一篇：[性能进化体系](performance-evolution.md)
* 下一篇：[容器化（上）：Spring 容器——一条流水线，三级扩展点](spring-container.md)
* 回到：[目录](README.md)
* 存储内核与崩溃恢复：[延伸候选池](README.md#延伸候选池存储内核留给存储专题)
