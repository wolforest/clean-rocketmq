# RPC 抽象

> 框架设计系列 · 第 12 篇 · [目录](README.md)

> 把网络层收进一个 rpc 模块，三个节点只是不同的处理器集合。

消息队列的网络层最容易长成大泥球：编解码、连接管理、线程池、业务处理器缠在一起。wolfmq 把这些收进独立的 rpc 模块，业务节点只注册处理器。这一篇讲它的形状与过渡态。

<img src="/docs/article/img/framework/rpc-abstraction.png" alt="rpc 模块的两套协议栈与三个节点的使用矩阵" />

## 一、rpc 模块收编了什么

* **连接与编解码**：`NettyServer` / `NettyClient`，共享 `NettyEncoder` / `NettyDecoder` / `HandshakeDecoder`，连接管理、空闲检测、TLS、HAProxy；
* **资源治理**：信号量许可（oneway / async）、`WriteBufferWaterMark`、线程池经 wolf 的 `ThreadPoolFactory` 创建；
* **协议**：移植的 RocketMQ remoting 线协议（`RocketMQSerializable`、`@RocketMQAction` 头部注解体系），加 gRPC 栈（RocketMQ v2 protobuf，经 `wolf-grpc-starter`）；
* **扩展点**：`RpcProcessor`（业务处理器）、`RpcHook`（钩子）、`RpcListener`（连接事件监听）——三节点全部通过注册处理器接入，不碰网络细节。

## 二、三个节点各用哪套

| 节点 | 前端 | 现状 |
|---|---|---|
| registry | 自有 RPC（remoting） | 完整 |
| store | 自有 RPC（remoting） | 4 个 processor：Consume / Subscription / Timer / Topic |
| broker | **gRPC** | `GrpcServer` + `GrpcMessageService`，拦截器链在 rpc 模块（`GlobalExceptionInterceptor` → `ContextInterceptor` → `HeaderInterceptor`），业务分发到 activity（Producer / Consumer / Route / Transaction / Client） |

broker 的 netty 版 `BrokerServer` 与 `RpcBootstrap` 是空壳（合计 42 行）——协议栈过渡态的如实记录：remoting 为 registry/store 的内部协议，gRPC 为 broker 的对外协议，两套并存。

## 三、gRPC 侧的形状

`GrpcServer` 实现 Lifecycle，装配期做四件事：`NettyServerBuilder` 配置（端口、`maxInboundMessageSize`、`maxConnectionIdle` 空闲断连）、挂拦截器链、选 epoll/nio 事件循环组、附 Channelz 与 reflection 服务。业务线程池同样来自 `ThreadPoolFactory`——第 5 篇的并发原语在这里复用。

## 四、RocketMQ 对照

上游 remoting 也是独立模块（编解码与连接管理复用），但业务侧的 processor 与 `BrokerController` 耦合：每个 processor 回头引用 controller 拿几十个依赖。rpc 模块的差别是方向：processor 只依赖 rpc 的契约与 common 的领域对象，不反向依赖任何节点——这也是 broker 的 netty 前端可以保持空壳的原因（换成谁都不影响业务层）。

## 系列

* 上一篇：[测试支撑](test-support.md)
* 下一篇：[wolf 的视角：底座](perspective-wolf.md)
