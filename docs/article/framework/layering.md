# 模块结构与分层

> 框架设计系列 · 第 7 篇 · [目录](README.md)

> 分层靠依赖方向守住，而不是靠架构图。

第三幕开始：wolfmq 怎么把框架落到自己的代码上。第一件事是分层——包名即层次，依赖方向即规则。

<img src="/docs/article/img/framework/layering.png" alt="store 的四层结构与实测依赖方向" />

## 一、四层四职责

store 与 broker 的包结构是同一套四层：

* `api/` — 对外契约与门面实现。store 的 `api/` 只有 7 个 `*Impl`（`MQStoreImpl`、`CommitLogStoreImpl`……），契约接口本身在 common；
* `domain/` — 领域逻辑。store 的 domain 下 9 个子域：commitlog、consumequeue、dispatcher、index、messagequeue、meta、offset、retention、timer；
* `infra/` — 没有业务语义的基础设施：`file/`（`DefaultMappedFile`、`AllocateMappedFileService`）、`memory/`（`TransientPool`、`CLibrary`）、`rocksdb/`、`cloud/`；
* `server/` — 运维装配：bootstrap（`ComponentRegister`、`StoreCheckpoint`）、rpc、ha。

broker 同样四层，registry 是简化版三段：domain / processor / server。

## 二、血缘

这套四层不是凭空设计的。上游 RocketMQ 的 store 根包平铺着 46 个类——`MessageStore` 接口、`DefaultMessageStore` 实现、Result/Status DTO、`StoreCheckpoint`、锁类混在一起；rocketmq-wolf 分支先在 5.2.x 上把它们排进四层；wolfmq 的 store 沿用同一套包名，做了两处调整：契约上提到 common（broker 只依赖契约），`store/api` 只留门面实现。

## 三、用 import 守住方向

分层的实质是 import 规则。store 模块在基线（afab80067）上的实测：

| 方向 | 结果 |
|---|---|
| infra → domain / server | **0 处** |
| domain → infra | 9 个文件，10 行 |
| domain → server | **4 处反向引用** |
| api → domain | 5 处（`*Impl` 调 Facade） |
| server → domain | 8 处（装配职责所在） |

infra 不依赖任何上层，这条最硬。domain → infra 合法（文件型实现要用基础设施）。domain → server 的 4 处是违规的：`MetaBootstrap` 与 `DefaultTopicService` 引用了 `server/bootstrap/StoreRegister`，`EnqueueService` 与 `MQBootstrap` 引用了 `server/ha` 的 `CommitLogSynchronizer`——都在装配与注册路径上，说明"注册与同步"还缺一个 domain 层的接口。如实记录：约定没有变成测试（第 10 篇），这 4 处就是未守住的证据。

## 四、模块间的关系

模块层与包层同构：registry 与 store 平级、互不依赖，只共享 common 与 rpc；唯一例外是 broker 依赖 store（内嵌部署，见第 3、14 篇）。

## 五、RocketMQ 对照

上游没有包级别的层次，也没有守方向的机制：store 是 broker 的库，broker 直接构造 `DefaultMessageStore`；infra 与 domain 的东西混在同一批类里。rocketmq-wolf 证明了包结构可以排整齐；wolfmq 加上的是依赖方向这条可测量的线。

## 系列

* 上一篇：[工具层、Buffer 与依赖管理](utils-buffer-and-deps.md)
* 下一篇：[领域层抽象](domain-abstraction.md)
