### Prerequisites

JDK 21 — the dependencies are compiled with `--enable-preview`,
a release runs only on the JDK it was compiled with (checked by the scripts).

Build the release from the project root (the distribution needs the whole reactor):

  `mvn clean package -DskipTests`

### Operating system tuning

The store maps commitLog files into memory (1GB each). Before deploying brokers
on Linux it is highly recommended to run **os.sh** once with root permission,
which tunes the operating system for the mmap based store (open file limits,
`vm.max_map_count`, page cache write back):

  `sudo sh bin/utils/os.sh`

Notes:

* Linux only, idempotent (running twice writes nothing twice)
* settings are persisted in `/etc/sysctl.d/99-wolfmq.conf`, the open file
  limits in `/etc/security/limits.conf`
* reference values tuned for the mmap based store, adjust them for the host:

  * `vm.max_map_count = 655360` (many mapped files)
  * `vm.swappiness = 1`
  * `vm.dirty_background_ratio = 50`, `vm.dirty_ratio = 50`
  * `vm.dirty_writeback_centisecs = 360000` — throughput friendly write back,
    but up to one hour of dirty pages can be lost on a power failure; lower it
    (e.g. `3000` = 30 seconds) if that risk is not acceptable
  * open files: `ulimit -n 655350`

### Cache utilities

* `bin/utils/setcache.sh` — set the kernel free memory water marks:
  `sudo sh bin/utils/setcache.sh 1` (GB). Sets `vm.min_free_kbytes` and keeps
  `vm.swappiness = 1` in sync with os.sh. `vm.extra_free_kbytes` was removed
  from the kernel, the argument is accepted but ignored.
* `bin/utils/cleancache.sh` — drop the page cache once:
  `sudo sh bin/utils/cleancache.sh`. It also drops the pages the mmap based
  store keeps mapped, so the next reads hit the disk again — a manual,
  last-resort operation, not part of any startup script.

### Quick start

  `sh bin/mqstart -e production`

starts a registry and a broker in one go (config dir, logs and console output
as documented below) and refuses to start when a wolfmq process is already
running. Stop it again with `sh bin/mqshutdown broker && sh bin/mqshutdown registry`.

### Start registry

* Unix platform

  `nohup sh bin/mqregistry &`

  specify the directory of the config files (default: `$WOLFMQ_HOME/conf`)

  `nohup sh bin/mqregistry -e production -p /path/to/conf &`

### Start broker

* Unix platform

  `nohup sh bin/mqbroker &`

  specify the directory of the config files (default: `$WOLFMQ_HOME/conf`)

  `nohup sh bin/mqbroker -e production -p /path/to/conf &`

### Shutdown

  `sh bin/mqshutdown registry`
  `sh bin/mqshutdown broker`

SIGTERM is sent first, the process gets 30 seconds
(`WOLFMQ_SHUTDOWN_TIMEOUT`) to shut down gracefully, then it is killed.

The launcher scripts write a pid file to `$WOLFMQ_LOG_DIR/<process>.pid`;
mqshutdown prefers it (after validating the process) and falls back to
matching the process list. One pid file holds one process: for multiple
instances on one host give each instance its own `WOLFMQ_LOG_DIR` and stop
them individually.

### Configuration

The config directory holds the yml files, only the properties to override need to
be listed (an unknown property makes the process fail to start):

* `broker.yml` — broker and embedded store configuration
* `store.yml` — store configuration, also used by the embedded store
* `registry.yml` — registry configuration (not read by the registry yet, it starts
  with the built-in defaults)

### Logs

The logs are written to `$WOLFMQ_LOG_DIR` (default: `$HOME/logs/wolfmq`), the console
only shows WARN and ERROR:

* `<process>.log` — rolling, 128MB × 10 days, 2GB total
* `gc_<pid>_<timestamp>.log` — gc log

Change with environment variables before starting:

* `WOLFMQ_LOG_DIR`, `WOLFMQ_LOG_LEVEL` (INFO), `WOLFMQ_CONSOLE_LEVEL` (WARN) —
  keep `WOLFMQ_LOG_DIR` free of spaces
* run in the foreground with INFO on the console: `WOLFMQ_CONSOLE_LEVEL=INFO sh bin/mqbroker`
* on `OutOfMemoryError` a heap dump is written to `$WOLFMQ_LOG_DIR/<process>.hprof`

### Environment profiles

The `-e/--env` option of the launchers (or the exported `WOLFMQ_ENV`) selects
a profile that provides the JVM defaults per process:

| profile | broker heap | registry heap | direct memory | notes |
|---|---|---|---|---|
| embedded | 128m / 256m | 64m / 128m | 256m | quick tests, C1 only |
| develop | 512m / 1g | 128m / 256m | 1g | NativeMemoryTracking on |
| **production** (default) | 8g / 15g | 512m / 512m | 8g | AlwaysPreTouch, ExitOnOutOfMemoryError |
| docker | 50% / 75% of cgroup RAM | 25% / 50% | 2g | heap sized from the container quota, the XMS/XMX overrides don't apply |
| benchmark | 2g / 4g | 512m / 512m | 16g | AlwaysPreTouch, no OOM exit |

All profiles except `benchmark` write an OOM heap dump to
`$WOLFMQ_LOG_DIR/<process>.hprof`.

The collector defaults to G1 with per-profile region/pause tuning; switch to
ZGC with `WOLFMQ_GC=zgc` (JDK 21 ships the non-generational ZGC, from JDK 23
on it is generational). The pause target (`MaxGCPauseMillis`) is honored by
both G1 and ZGC, the G1 region size is dropped under ZGC. The profile heap is
overridden per process by
`WOLFMQ_BROKER_XMS`, `WOLFMQ_BROKER_XMX`, `WOLFMQ_REGISTRY_XMS` and
`WOLFMQ_REGISTRY_XMX`; `WOLFMQ_DIRECT_MEMORY` overrides the profile direct
memory. `JAVA_OPT_EXT` is appended last and overrides everything:

  `JAVA_OPT_EXT="-XX:MaxDirectMemorySize=8g" nohup sh bin/mqbroker &`

Note: every message encoding thread holds a direct buffer of `maxRequestSize`
(130MB), size the direct memory accordingly.

### Benchmark

  `sh bin/benchmark/insert.sh` — write throughput of one commitLog, single/multi thread
  `sh bin/benchmark/commitlog.sh` — commitLog shards: 1 against 2/5/10 shards

### Troubleshooting

* port already in use: `lsof -nP -iTCP:<port> -sTCP:LISTEN`, then `sh bin/mqshutdown <name>`
* wrong java: the release needs JDK 21, check `java -version` of the resolved
  `$JAVA_HOME` (the scripts print it on mismatch) and set `JAVA_HOME` accordingly
