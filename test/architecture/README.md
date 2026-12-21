# wolfmq-architecture：依赖方向规则

把文档里的依赖约定变成测试。读的是 class 文件（ArchUnit 1.4.2，字节码级依赖），无环境依赖，约 3 秒，**随默认构建执行**。

规则来源：

- 模块层、四层：`docs/article/framework/layering.md`
- 子域方向、门面约束：`docs/project/design/broker-domain-dependency-analysis.md`、`store-domain-dependency-analysis.md`

## 规则一览

| 测试类 | 规则 |
|---|---|
| `ModuleDependencyTest` | common 不依赖任何模块；rpc→common；registry→common、rpc；store→common、rpc；broker→common、rpc、store，且 broker→store 只有 `EmbedStoreBootstrap → Store` 一条 |
| `LayerDependencyTest` | broker 与 store 各自：infra ↛ domain/api/server；api ↛ infra/server；domain ↛ server；domain→api 仅限 `*Bootstrap`（注册 Controller/`*Impl` 的组合根） |
| `SubDomainDependencyTest` | 子域只能依赖白名单里的兄弟子域；`commitlog.file` 只能被 `commitlog` 与 `dispatcher` 引用；`messagequeue` 访问 `commitlog` 只能经 `CommitLogFacade`；新增子域必须有规则条目 |

## 棘轮：已知违规清单

每条规则断言"实际违规集合 == 已知清单"：

- 出现清单外的违规 → 失败，列出 `+` 项。先修掉；确实要保留的，经评审后加入清单。
- 清单里的违规消失 → 同样失败，列出 `-` 项。把它从清单删掉，避免清单腐化。

当前清单（都在代码里，带出处）：

- store `domain → server` 4 个类：`MetaBootstrap`、`DefaultTopicService` → `server.bootstrap.StoreRegister`；`EnqueueService`、`MQBootstrap` → `server.ha` 的 `CommitLogSynchronizer`
- store `meta → consumequeue` 2 对：`MetaBootstrap`、`DefaultTopicService` → `ConsumeQueueFacade`

## 运行

```sh
# 默认构建即执行；单独跑：
mvn -pl test/architecture -am test -Dtest='*DependencyTest' -Dsurefire.failIfNoSpecifiedTests=false
```

只有类名以 `DependencyTest` 结尾的才被默认执行（surefire include）。需要启动进程的用例属于 `test/integration`，那边默认不跑。
