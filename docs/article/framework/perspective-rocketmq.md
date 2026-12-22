# rocketmq 的视角：隐式的框架

> 框架设计系列 · 第 15 篇 · [目录](README.md)

> 上游没有框架这个词，但框架的件都在——只是没有形状。

系列开头（第 1 篇）从外面看了上游的"框架缺失"。这一篇只看上游自己：RocketMQ 里哪些东西其实是框架件，哪些值得带走，哪些留在原地。

<img src="/docs/article/img/framework/perspective-rocketmq.png" alt="上游的巨类与平铺，以及沉淀到 wolf 与 wolfmq 的原语" />

## 一、框架件在哪

以下均以 rocketmq-comment（官方布局注释版，29802331a）为准：

* **`ServiceThread`**（`common/ServiceThread.java`）：可唤醒循环基类——上游最接近"框架"的发明，几十个后台线程继承它；
* **`TransientStorePool`**：mlock 锁页的直接内存写缓存池——写路径的关键优化件；
* **plugin / hook 机制**（`store/plugin/`、`store/hook/`）：`MessageStoreFactory` + `AbstractPluginMessageStore` 包装存储实现，`PutMessageHook` / `SendMessageBackHook` 挂写路径；
* **锁类**：`PutMessageLock` / `PutMessageSpinLock`——后来在 wolfmq 里改名为 `CommitLogLock` 成为领域设施。

## 二、没有形状的部分

同一批类里：store 根包平铺 46 个类（契约、实现、DTO、锁混住），`BrokerController` 约 3000 行、125 个依赖对象（`shutdownBasicService()` 281 行、55 次关闭调用），`MixAll` 什么都装。框架件被淹没在巨类的海洋里——这就是第 1 篇说的"框架没有形状的税"。

## 三、值得带走的与留在原地的

沉淀到 wolf 的：`ServiceThread`（加 started CAS 可重启，唤醒逻辑拆成 `WakeupCoordinator`）、线程池工厂、utils 的组织方式。沉淀到 wolfmq 思路的：plugin/hook 的扩展点思想（对应 `CommitHandler`、`RpcHook`）、TransientStorePool（对应 `TransientPool`）。

留在原地的：巨类编排、平铺结构、无留痕的命名——它们是重构分支（rocketmq-wolf，第 2 篇）要解决、重写（wolfmq）才能彻底解开的。

## 四、上游自己的演进

上游并非静止：5.x 引入 `StoreType` / `MessageStoreStateMachine`（store 根包里能看到），controller / DLedger 走主从自动切换，RocksDB 版 ConsumeQueue 出现在 rocketmq-wolf。框架意识在生长，但每一步都被兼容性拖着——这正是 wolfmq 选择重写的原因。

## 五、对照表

| | rocketmq（上游） | wolfmq |
|---|---|---|
| 框架件 | 有（ServiceThread、plugin、pool） | 有且收进框架（wolf）或领域设施（common） |
| 形状 | 散在巨类与平铺包里 | 四层包结构 + 依赖方向（第 7 篇） |
| 扩展点 | plugin / hook | CommitHandler / FlushManager / 四类后端 / RpcHook |
| 命名 | 无留痕 | `@renamed` 42 处 |

## 六、结语

三个视角到此齐了：rocketmq 证明框架件可以凭工程直觉长出来，也证明了没有形状的代价；wolf 证明这些件可以抽出来独立成长；wolfmq 证明有底座的重写可以买回结构自由度。一条线（读懂 → 重构 → 沉淀 → 重写）走到这里，框架的答案完整了。

## 系列

* 上一篇：[wolfmq 的视角：结构自由度](perspective-wolfmq.md)
* 下一篇：[扩展性：接缝在哪里](extensibility.md)
