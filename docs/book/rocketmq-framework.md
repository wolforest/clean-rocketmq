# 进度

> 基线 `rocketmq-comment` `29802331a`（2026-12-17）。正文在 [framework/](framework/) 目录，一文件一篇。
> 路径写法：Java 文件省略 `src/main/java/org/apache/rocketmq/` 前缀，例如 `broker/BrokerController.java:504` 指 `broker/src/main/java/org/apache/rocketmq/broker/BrokerController.java` 第 504 行。
> 行数口径：未特别说明时为有效行（去掉注释和空行）。

- [x] 1 框架定义 — [framework-definition.md](framework/framework-definition.md)
- [x] 2 框架要素 — [framework-elements.md](framework/framework-elements.md)
- [x] 3 通用框架实现
  - [x] 3.1 版本控制 — [versioning.md](framework/versioning.md)
  - [x] 3.2 utils封装 — [utils.md](framework/utils.md)
  - [x] 3.3 通用设施（日志、线程与生命周期、配置） — [common-facilities.md](framework/common-facilities.md)
- [x] 4 RocketMQ框架实现
  - [x] 4.1 业务utils — [business-utils.md](framework/business-utils.md)
  - [x] 4.2 领域层抽象
    - [x] 4.2.1 领域对象 — [domain-model.md](framework/domain-model.md)
    - [x] 4.2.2 DTOs — [domain-model.md](framework/domain-model.md)
    - [x] 4.2.3 VOs — [domain-model.md](framework/domain-model.md)
    - [x] 4.2.4 异常约定 — [exception-convention.md](framework/exception-convention.md)
    - [x] 4.2.5 锁 — [locks.md](framework/locks.md)
    - [x] 4.2.6 领域服务接口 — [service-interfaces.md](framework/service-interfaces.md)
  - [x] 4.3 测试支撑 — [test-support.md](framework/test-support.md)
  - [x] 4.4 代码规则约束 — [code-rules.md](framework/code-rules.md)
    - [x] 命名约定
    - [x] 分层约定
- [x] 5 RPC抽象 — [rpc-abstraction.md](framework/rpc-abstraction.md)
  - [x] 5.1 命令模型与帧格式
  - [x] 5.2 契约与分发
  - [x] 5.3 门面与两套协议栈
- [x] 6 深入学习
  - [x] 6.1 软件架构分析 — [architecture-and-dependency.md](framework/architecture-and-dependency.md)
  - [x] 6.2 软件依赖分析 — [architecture-and-dependency.md](framework/architecture-and-dependency.md)
  - [x] 6.3 软件工程实践 — [engineering-practice.md](framework/engineering-practice.md)
  - [x] 6.4 编程语言经验 — [language-and-thoughts.md](framework/language-and-thoughts.md)
  - [x] 6.5 编程思想沉淀 — [language-and-thoughts.md](framework/language-and-thoughts.md)
