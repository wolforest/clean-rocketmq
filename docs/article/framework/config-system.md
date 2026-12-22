# 配置体系

> 框架设计系列 · 第 17 篇 · [目录](README.md)

> 配置按领域聚合，而不是平铺成几百个字段。

配置是框架的另一张脸：上游 `BrokerConfig` 平铺上百个字段，读代码的人要在几百行 setter 里找语义。wolfmq 按领域聚合，配置类即领域地图。

<img src="/docs/article/img/framework/config-system.png" alt="三份 yml 到配置类再到聚合与角色的映射" />

## 一、三份 yml，三个节点

`distribution/conf/` 下三份配置：`store.yml`、`broker.yml`、`registry.yml`，每个节点一份，加载用 wolf 的 `YamlUtil` 加命令行参数（`StoreConfigLoader` 等，`common/config/cli/`）。

## 二、按领域聚合

`StoreConfig` 不平铺，而是聚合子配置对象：`CommitConfig`（分片、刷盘、瞬池开关）、`ConsumeQueueConfig`、`IndexConfig`、`MetaConfig`、`RetentionConfig`、`KVConfig`、`CheckpointConfig`，外加 `StorePath`（目录布局）。`StoreConfig.getCommit()` 出来的就是写路径的全部配置——找配置即找领域。

## 三、角色与环境显式建模

`config/env/` 里角色是类型不是标志位：`ServerRole` 之下有 `Master` / `Slave`，环境有 `Develop` / `Production`。一个节点的身份（谁、在什么环境）由配置对象表达，代码里出现的是 `Master` 类型而不是散落的 boolean。

## 四、配置与注册的交界

配置还参与身份注册：`StoreRegister`（第 20 篇）把 `StoreConfig` 的 cluster / group / 地址 / HA 地址 / 超时组装成 `StoreInfo` 上报——配置即身份的来源。权限合并（`mergeServerPermission`）也在这一层完成。

## 五、RocketMQ 对照

上游的 `BrokerConfig` 与 `MessageStoreConfig` 平铺字段、setter 齐全，rocketmq-wolf 的 README 用一张"所有配置项"的图来呼唤文档——平铺的代价可见。wolfmq 的聚合不减少配置总量，只减少"找到一项配置"的成本：领域 → 配置类 → 字段，两层可查。

## 系列

* 上一篇：[扩展性：接缝在哪里](extensibility.md)
* 下一篇：[可观测性挂钩](observability-hooks.md)
