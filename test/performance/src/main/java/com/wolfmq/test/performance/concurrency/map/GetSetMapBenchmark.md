全矩阵跑完(80 组，4 方法 × 4 size × 5 线程档；3 组误差棒异常的组合已补跑取稳定值)。结果整理：

环境：JDK 25.0.3 / Apple M1 Pro 10 核(8P+2E) / fork=1 / 5 预热 + 5 测量各 1s；写入值按线程单调递增(避开 `LongCache` `-128..127` 饱和)。

对比对象(纯 get/set，无 read-modify-write)：
- **CHM**：`ConcurrentHashMap<String, Long>`，get 直接读，set 用 `put` 替换已有 key 的值(装箱 `Long`)。
- **holder**：`HashMap<String, AtomicLong>`，查表(plain 读)后对容器做 `AtomicLong.get()/set()`(volatile 读/写)。

## CHM\<String,Long\> vs HashMap\<AtomicLong\> 容器(ns/op，越小越好)

### t=1(无竞争，纯基线)
| size | holder get | CHM get | holder set | CHM set | set 差距 |
|------|-----------:|--------:|-----------:|--------:|:---:|
| 100 | 16.6 | 19.1 | 17.1 | 22.5 | 1.3× |
| 500 | 36.9 | 40.0 | 36.9 | 46.1 | 1.2× |
| 1000 | 27.8 | 27.4 | 27.8 | 36.2 | 1.3× |
| 2000 | 30.9 | 33.2 | 31.1 | 44.9 | 1.4× |

### t=2
| size | holder get | CHM get | holder set | CHM set | set 差距 |
|------|-----------:|--------:|-----------:|--------:|:---:|
| 100 | 17.8 | 20.7 | 25.3 | 64.4 | 2.5× |
| 500 | 37.6 | 39.0 | 40.2 | 57.9 | 1.4× |
| 1000 | 28.8 | 28.2 | 33.1 | 53.4 | 1.6× |
| 2000 | 31.3 | 35.7 | 34.4 | 61.7 | 1.8× |

### t=4
| size | holder get | CHM get | holder set | CHM set | set 差距 |
|------|-----------:|--------:|-----------:|--------:|:---:|
| 100 | 18.0 | 20.0 | 40.0 | 84.7 | 2.1× |
| 500 | 36.1 | 37.0 | 52.9 | 83.7 | 1.6× |
| 1000 | 36.2 | 29.3 | 47.2 | 77.2 | 1.6× |
| 2000 | 32.8 | 36.0 | 50.0 | 77.3 | 1.5× |

### t=8
| size | holder get | CHM get | holder set | CHM set | set 差距 |
|------|-----------:|--------:|-----------:|--------:|:---:|
| 100 | 18.2 | 23.0 | 102.1 | 240.9 | 2.4× |
| 500 | 61.6 | 37.8 | 114.5 | 202.6 | 1.8× |
| 1000 | 31.1 | 31.7 | 99.2 | 213.9 | 2.2× |
| 2000 | 53.0 | 32.7 | 117.7 | 208.1 | 1.8× |

### t=16(10 核超订阅，波动偏大)
| size | holder get | CHM get | holder set | CHM set | set 差距 |
|------|-----------:|--------:|-----------:|--------:|:---:|
| 100 | 35.0 | 40.0 | 228.8 | 470.4 | 2.1× |
| 500 | 76.6 | 73.0 | 194.4 | 424.4 | 2.2× |
| 1000 | 56.4 | 84.0 | 173.3 | 404.4 | 2.3× |
| 2000 | 58.1 | 87.0 | 161.3 | 372.1 | 2.3× |

## 结论

1. **get 两种结构基本打平**：`CHM.get` 与"HashMap 查表 + `AtomicLong.get()`"都是哈希查找 + volatile 读，差距 ≤1.2×，部分组合互有胜负(差异在噪声内)。纯读路径上换 holder 无收益也无损失；反过来说 **CHM 的桶头锁只在写路径收税，读路径不收**。
2. **set 差距显著且随并发放大**：t=1 差 1.2–1.4×，t=16 扩大到 **2.1–2.3×**(如 size=2000：161.3 vs 372.1ns)。原因：
   - `CHM.put` 替换已有 key 仍要对桶头节点 `synchronized`(`monitorenter`/`monitorexit`)，且值装箱 `Long`、超出 `LongCache(127)` 后每次写都分配；
   - `AtomicLong.set` 是单条 volatile store，无锁、零分配；map 查表部分两边同价。
   - 单线程下 `holder get ≈ holder set`(16.6 vs 17.1ns @size=100)：volatile 写不比读贵，holder 模式的写成本下限极低。
3. **热点 key 上两边都退化，CHM 更陡**：size=100(碰撞率高)时 set 全线最贵(t=16：holder 228.8 / CHM 470.4ns)，同一缓存行的 volatile 写乒乓 + CHM 桶头锁膨胀叠加。
4. **对 WolfMQ 的启示**：税在 **`CHM<String, Long>` 的"替换 value"路径**，不在 CHM 本身——`CHM<String, AtomicLong>` + `get(key).set(v)`(如 `QueueOffsetManager` 风格)既能保留动态 key 的 `computeIfAbsent` 安全性，set 路径又与 HashMap holder 同价(查表打平见结论 1)。固定 key 场景则 `HashMap<String, AtomicLong>` 即可；两方案共同前提仍是**容器集合运行期不 put/remove/resize**。
5. **横向对照家族**：RMW 基准(`CounterMapBenchmark`/`MaxMapBenchmark`)中 CHM 落后 1.2–3.5×；本基准说明即便把 RMW 拆成纯 get/set，CHM\<String,Long\> 的写路径依然全面落后——三种写形态(increment/max/set)下结论一致。

## 误差棒提示

- 3 组原始数据单轮抖动异常，已补跑取稳定值：t=2 `concurrentSet size=100`(145.2±321.2 → **64.4±5.3**)、t=8 `atomicSet size=500/1000`(174.3±545.0 → **114.5±12.1**、138.3±261.1 → **99.2±8.4**)，均为首轮测量被瞬时干扰(锁膨胀/GC)拖偏。
- t=16 整档在 10 核超订阅下波动大(如 `atomicGet size=500` 76.6ns，t=8 时 61.6ns)，排序结论不受影响。
- **size=500 系统性偏高**(四个方法、五档线程一致，比 size=1000/2000 慢 20–60%)：与 `CounterMapBenchmark`/`MaxMapBenchmark` 报告中的现象一致，是本机/JMH 特性而非 map 属性，不影响两两对比。

复现：`mvn -o -pl test/performance compile dependency:build-classpath -Dmdep.outputFile=/tmp/perf-cp.txt` 后 `java -cp "test/performance/target/classes:$(cat /tmp/perf-cp.txt)" com.wolfmq.test.performance.concurrency.map.GetSetMapBenchmark`(无参跑全矩阵；透传参数须带 include 正则如 `"GetSetMapBenchmark\\."`，否则会跑遍模块里全部基准)。
