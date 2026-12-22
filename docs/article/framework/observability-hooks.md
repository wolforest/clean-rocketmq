# 可观测性挂钩

> 框架设计系列 · 第 18 篇 · [目录](README.md)

> 框架内建埋点接口，默认 Noop 实现——业务代码接入零成本，关掉也零成本。

可观测性在 wolfmq 里是 common 的一个包（`monitor/`，32 个文件），六个子域。这一篇讲它的形状与成熟度。

<img src="/docs/article/img/framework/observability-hooks.png" alt="monitor 六件套与 Tracer 的三种实现" />

## 一、六件套

`common/monitor/` 下六个子包：

* `trace/` — 分布式追踪：`Tracer` / `Span` / `TraceContext` 接口 + `TracerFactory`；
* `metrics/` — 指标：`MetricsRecorder` 接口 + `NoopMetricsRecorder` 默认实现，handler / model / store 分层；
* `telemetry/` — 遥测上报：`Telemetry` / `TelemetryFactory`；
* `alert/` — 告警接口；
* `logs/` — 日志桥接；
* `context/` — 跨边界上下文（`Context` / `ContextPropagator` / `Labels`）。

## 二、Noop 优先

与 Buffer 案例（第 6 篇）相反，可观测性走的是"接口 + Noop 默认"：`NoopMetricsRecorder` 空实现默认在场，业务代码直接调用埋点接口，接入实现时零改动，关闭时也零改动。埋点是框架该内建的能力——如果留到业务代码里各自打日志，后期就拼不回来了。

## 三、Tracer 的三种实现

`trace/` 下三个实现包：`noop/`（默认）、`open/`（OTel 风格）、`wolf/`（自研，含 `FileAppender` 本地导出）。三实现并列说明该层仍在演进——选择哪种导出（OTel 协议、本地文件、还是自定义）尚未收敛，接口先行、实现待定，与 Buffer 同属"抽象先于接线"。

## 四、诚实标注成熟度

六件套的成熟度不一：metrics 有完整的 handler/model/store 分层，alert 与 telemetry 还很薄。本文以 HEAD（afab80067）为准如实记录，动笔后若结构变化，按当时 HEAD 复核。

## 五、RocketMQ 对照

上游有 `mqtrace` 包与 `BrokerMetricsManager`，挂在 broker 一侧；trace 上报走 `SendMessageContext` 穿透 RPC 头。wolfmq 的差别是位置：可观测性放进 common 作为框架要素（六件套 + 工厂），而不是 broker 的附属品——任何节点（registry / store）都能接同一套埋点接口。

## 系列

* 上一篇：[配置体系](config-system.md)
* 下一篇：[性能进化体系](performance-evolution.md)
