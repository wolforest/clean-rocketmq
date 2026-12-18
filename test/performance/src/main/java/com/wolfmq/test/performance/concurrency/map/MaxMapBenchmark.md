全矩阵跑完(40 组，全在预期内)。结果整理：

环境：JDK 25.0.3 / Apple M1 Pro 10 核(8P+2E) / fork=1 / 5 预热 + 5 测量各 1s；值按线程单调递增(模拟 offset/checkpoint 高水位，避开 `LongCache` `-128..127` 饱和)；broker+registry 空闲挂着(<1% CPU)。

## CHM.merge(Math::max) vs HashMap\<AtomicLong\>.accumulateAndGet(Math::max)(ns/op,越小越好)

### t=1(无竞争，纯基线)
| size | AtomicLong | CHM.merge | merge 慢 |
|------|-----------:|----------:|:---:|
| 100 | 17.9 | 24.9 | 1.4× |
| 500 | 37.7 | 48.7 | 1.3× |
| 1000 | 30.4 | 37.9 | 1.2× |
| 2000 | 34.4 | 42.5 | 1.2× |

### t=2
| size | AtomicLong | CHM.merge | merge 慢 |
|------|-----------:|----------:|:---:|
| 100 | 27.8 | 49.3 | 1.8× |
| 500 | 41.8 | 57.3 | 1.4× |
| 1000 | 34.8 | 51.0 | 1.5× |
| 2000 | 35.6 | 61.2 | 1.7× |

### t=4
| size | AtomicLong | CHM.merge | merge 慢 |
|------|-----------:|----------:|:---:|
| 100 | 37.5 | 131.9 | 3.5× |
| 500 | 46.7 | 73.5 | 1.6× |
| 1000 | 44.9 | 68.3 | 1.5× |
| 2000 | 43.1 | 72.0 | 1.7× |

### t=8
| size | AtomicLong | CHM.merge | merge 慢 |
|------|-----------:|----------:|:---:|
| 100 | 110.5 | 233.3 | 2.1× |
| 500 | 99.2 | 204.2 | 2.1× |
| 1000 | 123.2 | 203.2 | 1.7× |
| 2000 | 126.5 | 210.3 | 1.7× |

### t=16
| size | AtomicLong | CHM.merge | merge 慢 |
|------|-----------:|----------:|:---:|
| 100 | 235.4 | 492.9 | 2.1× |
| 500 | 248.6 | 438.0 | 1.8× |
| 1000 | 208.9 | 351.0 | 1.7× |
| 2000 | 190.1 | 344.4 | 1.8× |

## 结论

1. **`HashMap<String, AtomicLong>.accumulateAndGet(Math::max)` 全线胜出**：单线程快 1.2–1.4×，高并发下扩大到 **1.7–2.1×**；t=4 的热点 key(size=100)上最明显(131.9 vs 37.5ns，**3.5×**)。
2. **差距随并发放大，原因在容器锁与装箱而非归约函数**：
   - `CHM.merge` 对已存在 key 每次直接对桶头节点加 `synchronized` 锁(`monitorenter`/`monitorexit`)，超过 `LongCache(127)` 后入参和 `BiFunction<Long, Long, Long>` 返回值还涉及 `Long` 装箱分配；热点碰撞时桶头锁还会膨胀(如 t=4 size=100 从前 4 轮 warmup 的 ~65ns 在第 5 轮跳升至 ~130ns)。
   - `AtomicLong.accumulateAndGet(v, Math::max)` 是无锁 `weakCompareAndSetVolatile` 循环，`LongBinaryOperator` 全程原始 `long` 无装箱且 `Math::max` 被 JIT 内联。
   - 横向对照 `CounterMapBenchmark`(`incrementAndGet` vs `CHM.merge(Long::sum)`)：整体量级与倍数高度一致，即使 `accumulateAndGet` 走的是软件 CAS 循环(而非 `incrementAndGet` 的硬件原子加)，在分散 key 并发更新下依然大幅领先 `CHM.merge`。
3. **map 尺寸影响较小**(100–2000 内两者趋稳)：随机 key 下 size=100 碰撞率更高，CHM 的桶头锁退化更显著(t=16 时 size=100 492.9ns vs size=2000 344.4ns)。
4. **误差棒提示**：t=4 merge size=100(±26.0ns / 20%，含锁膨胀)、t=4 merge size=1000/2000(±18–24%)、t=4 atomic size=1000/2000(±21–25%)、t=8 atomic size=500(±26.1ns / 26%，仅第 1 轮测量抖动，第 2–5 轮稳在 ~96ns)偏大；其余组合误差多在 10% 左右或以内，不影响排序结论。
5. **代价与 WolfMQ 场景启示**：
   - `HashMap` 本身非线程安全，只适用于**key 集合固定、运行期无 put/resize/remove** 的场景。
   - 对照 `MemoryCheckpointStore` 的 6 处 `CHM.merge(..., Math::max)`：
     - 按 `shardId` 索引的 4 个 map(`commitOffsetMap`/`dispatchedOffsetMap`/`masterOffsetMap`/`indexedOffsetMap`)在 `shardingNumber` 固定后 key 集合不变，适合换 `HashMap<Integer, AtomicLong>`(或直接用 `AtomicLong[]`)。
     - 按 `topic@queueId` 索引的 2 个 map(`queueOffsetMap`/`queueCommitOffsetMap`)存在运行期动态新增 topic/queue 的可能，不能直接用无并发保护的 `HashMap`，可参考仓内 `QueueOffsetManager` 用 `ConcurrentHashMap<String, AtomicLong>` + `computeIfAbsent` + `accumulateAndGet(v, Math::max)`，热路径同样避开 `CHM.merge` 的桶头锁与装箱。

复现：`mvn -o -pl test/performance compile dependency:build-classpath -Dmdep.outputFile=/tmp/perf-cp.txt` 后 `java -cp "test/performance/target/classes:$(cat /tmp/perf-cp.txt)" com.wolfmq.test.performance.concurrency.map.MaxMapBenchmark`(无参跑全矩阵；透传参数须带 include 正则如 `"MaxMapBenchmark\\."`，否则会跑遍模块里全部基准)。
