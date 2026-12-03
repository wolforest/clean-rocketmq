# bin-test — distribution/bin shell 脚本测试

测试 `distribution/bin` 下的 8 个 shell 脚本（mqbroker/mqregistry/mqstart/mqshutdown + lib/{launcher,jvm,runbroker,runserver}.sh + utils/os.sh + README 文档准确性）。

## 运行

```sh
# 静态 + 单元/契约（零真实 JVM，秒级）
sh distribution/bin-test/run_tests.sh

# 静态 + 单元/契约 + 集成（需发布目录 + 端口空闲）
WOLFMQ_DIST_DIR="$PWD/distribution/target/wolfmq-0.2.0/wolfmq-0.2.0" \
  sh distribution/bin-test/run_tests.sh
```

前置：`bats`（brew install bats-core）、`shellcheck`。集成测试还需要 `lsof`。

## 测试分层

| 层 | 文件 | 说明 |
|---|---|---|
| L1 静态 | run_tests.sh 内置 | `sh -n` + shellcheck（过滤已知接受项：SC2046/SC2034/SC2031/SC2030/SC1091/SC3045） |
| L2 单元 | mqshutdown.bats | fake pgrep/ps/kill 注入，零真实进程测 pid 校验/回退/多 PID/强杀/ERROR |
| L3 契约 | entries.bats | mqbroker/mqregistry/mqstart 的 -h、缺值报错、校验、转发正确性（fake java 记录参数） |
| L4 集成 | integration.bats | 真实 JVM 启停全链路（gated：WOLFMQ_DIST_DIR + 端口空闲才跑） |

## 核心技术：fakebin（PATH 劫持）

每个测试在 `mktemp -d` 沙箱中运行，`PATH=fakebin:...` 前置注入四个 fake 命令：

* **pgrep**：从进程剧本文件（`processes`）按 ERE 过滤出 pid —— 场景即数据
* **ps**：支持 `-p PID -o command=`（回显剧本行）与 `-o stat= -p PID`（存活→S，否则 Z）
* **kill**：`-0` 探测存活文件；SIGTERM 移出存活集；`-9` 无条件移除
* **java**：`-version` 报 21（通过版本锁）；其余调用记录到 `java-args.log` 供断言

环境注入：`JAVA_HOME`→fakehome、`WOLFMQ_HOME`/`WOLFMQ_LOG_DIR`→沙箱、`WOLFMQ_ENV` 按用例。
被测脚本在 setup 时从真实 `distribution/bin` 复制进沙箱——**永远测当前代码**。

进程剧本文件（每行 `pid 主类 其余参数`）+ 存活集（`alive`）+ 豁免集（`survives`=模拟 SIGTERM 杀不死）
三个文件构成全部场景输入；`FAKE_KILL9_FAILS=1` 可构造"连 SIGKILL 都无效"的 ERROR 路径。

## 已覆盖用例（19 + 集成 1）

mqshutdown：usage/-h/--help/未知名、无进程+陈旧 pid 清理、非数字 pid 回退、
死 pid 回退失败、happy path（SIGTERM 记录/停止/清理）、pgrep 回退、多 PID、
强杀成功、强杀失败 ERROR、all 顺序。

entries：mqbroker/mqregistry 的 -h/--help、`-p` 缺值/目录不存在/相对路径绝对化、
`-e` 导出+转发、双入口对称、mqstart -h（防重入前可见）/防重入/happy path。

已知缺陷回归位（skip 状态，修复后移除 skip 即转绿）：
* 缺值判断 `[ $# -ge 2 ]` 应改 `[ $((i + 1)) -lt $argc ]`（A，mqbroker/mqregistry/mqstart 同改）
* 等号形式 `--configPath=dir` 绕过校验（C，锁定现状的记录型用例）

## 集成测试数据隔离

integration.bats 把 `rootDir` 指向沙箱，**不触碰 `~/mq` 真实数据**；
日志/pid 文件落 `$WOLFMQ_LOG_DIR`（沙箱），teardown 全清理。
