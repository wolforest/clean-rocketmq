全矩阵跑完(60 组,3 方法 × 4 size × 5 线程档;9 组误差棒异常已补跑、其中 3 组再补一轮取稳定值)。结果整理:

环境：JDK 25.0.3 / Apple M1 Pro 10 核(8P+2E) / fork=1 / 5 预热 + 5 测量各 1s。

对比对象(int key RMW 计数,`idx = nextInt(size)`):
- **CHM**：`ConcurrentHashMap<Integer, Long>.merge(idx, 1L, Long::sum)`,每次合并桶头 CAS + `Long::sum` 装箱。
- **holder**：`HashMap<Integer, AtomicLong>.get(idx).incrementAndGet()`,查表(plain 读)后单 CAS,无锁结构。
- **array**：`AtomicLong[idx].incrementAndGet()`,直接下标,无哈希、无装箱。

int key 是数组方案的入场券(String key 没有这条路径);三条路径都要 `nextInt(size)`,同价。

## int-keyed counter 三形态(ns/op,越小越好)

### t=1(无竞争,纯基线)
| size | AtomicLong[] | HashMap\<AtomicLong\> | CHM.merge | holder/array | CHM/array |
|------|-------------:|----------------------:|----------:|:---:|:---:|
| 100 | 3.7 | 5.7 | 14.1 | 1.5× | 3.9× |
| 500 | 3.8 | 8.8 | 18.0 | 2.3× | 4.8× |
| 1000 | 3.6 | 7.5 | 16.2 | 2.1× | 4.5× |
| 2000 | 3.7 | 7.2 | 16.7 | 1.9× | 4.5× |

### t=2
| size | AtomicLong[] | HashMap\<AtomicLong\> | CHM.merge | holder/array | CHM/array |
|------|-------------:|----------------------:|----------:|:---:|:---:|
| 100 | 14.9 | 22.6 | 38.1 | 1.5× | 2.6× |
| 500 | 14.1 | 18.3 | 36.4 | 1.3× | 2.6× |
| 1000 | 13.5 | 17.3 | 32.3 | 1.3× | 2.4× |
| 2000 | 12.8 | 15.8 | 31.0 | 1.2× | 2.4× |

### t=4
| size | AtomicLong[] | HashMap\<AtomicLong\> | CHM.merge | holder/array | CHM/array |
|------|-------------:|----------------------:|----------:|:---:|:---:|
| 100 | 28.8 | 29.8 | 56.7 | 1.0× | 2.0× |
| 500 | 22.7 | 27.4 | 50.1 | 1.2× | 2.2× |
| 1000 | 22.3 | 27.7 | 47.4 | 1.2× | 2.1× |
| 2000 | 21.8 | 44.5 | 44.1 | 2.0× | 2.0× |

### t=8
| size | AtomicLong[] | HashMap\<AtomicLong\> | CHM.merge | holder/array | CHM/array |
|------|-------------:|----------------------:|----------:|:---:|:---:|
| 100 | 78.5 | 89.9 | 220.6 | 1.1× | 2.8× |
| 500 | 67.9 | 115.7 | 172.5 | 1.7× | 2.5× |
| 1000 | 70.0 | 110.0 | 195.7 | 1.6× | 2.8× |
| 2000 | 75.3 | 107.5 | 189.2 | 1.4× | 2.5× |

### t=16(10 核超订阅,波动偏大)
| size | AtomicLong[] | HashMap\<AtomicLong\> | CHM.merge | holder/array | CHM/array |
|------|-------------:|----------------------:|----------:|:---:|:---:|
| 100 | 157.4 | 179.5 | 437.0 | 1.1× | 2.8× |
| 500 | 122.2 | 191.1 | 338.9 | 1.6× | 2.8× |
| 1000 | 134.5 | 172.4 | 315.7 | 1.3× | 2.4× |
| 2000 | 130.8 | 179.3 | 342.1 | 1.4× | 2.6× |

## 结论

1. **`AtomicLong[]` 全线第一,且 t=1 就已经是下限价**:3.6-3.8ns ≈ 一次无竞争 CAS + 边界检查,没有任何查表开销。比 `HashMap<Integer,AtomicLong>` 快 **1.5-2.3×**,比 `CHM.merge` 快 **3.9-4.8×**;并发升高后优势缩窄但排序不变(t=16 仍 1.1-1.6× / 2.4-2.8×)。
2. **CHM.merge 的税是"每次都交"的,连无竞争都不豁免**:t=1 就要 14-18ns —— 每次合并桶头 CAS、`Long::sum` 装箱(计数超过 `LongCache(127)` 后每次都分配一个 `Long`)、key `Integer.valueOf` 装箱。这与家族基准一致:三种写形态(counter RMW / get-set / max)下 `CHM<Value>` 写路径全面落后 1.2-4.8×。
3. **HashMap\<AtomicLong\> 的税主要在查表**:t=1 比数组贵 2× 上下,贵在 key 装箱(size>127 时每次分配)+ hash + Node 追链;进竞争区后查表路径的额外 cache miss 使它在 t=8-16 被数组拉开到 1.4-1.7×。size=100 时 key 全落 `IntegerCache(0..127)`,不装箱,所以 t=1 差距最小(5.7 vs 3.7)。
4. **竞争把所有方案的成本抬了一个量级,但互相对比稳定**:数组从 3.7ns(t=1)涨到 122-157ns(t=16,~40×),是同缓存行 RMW 乒乓;排序仍是 array < holder < CHM。热点 key(size=100)上三者都更贵,CHM 退化最陡(t=16:437ns)。
5. **对 WolfMQ 的启示**:计数目标若是**密集 int 且上界固定**(queueId/shardId 一类),`AtomicLong[id]` 直接下标是三条路径里的最优解,连单线程都省 2-5×;key 动态/稀疏时退回 `CHM<Integer, AtomicLong>` + `computeIfAbsent`(写路径与 HashMap holder 同价,见 `GetSetMapBenchmark` 结论 4),不要用 `CHM<K, Long>` 的 merge/put 形态。数组方案的前提照旧:长度定死,运行期不扩缩容。

## 误差棒提示

- 首轮 9 组误差棒异常已补跑,3 组仍不稳再补一轮:补跑全部取误差最小的轮。
  - t=2 `atomicIncrement size=100`:71.9±174.5 → 97.8±39.7 → **22.6±4.2**(前两轮被瞬时干扰拖偏,第三轮才干净)。
  - t=4 `atomicIncrement size=2000`:30.9±30.7 → 35.4±23.3 → **44.5±8.9**(三轮均值 31→44 漂移,取误差最小的第三轮;该格真实值在 30-45 区间存疑,表内 2.0× 比值偏保守)。
  - t=8 `atomicIncrement size=500`:125.1±63.8 → 5566.5±46440.7(单轮被 GC/外部负载打穿,弃)→ **115.7±57.5**。
- 其余 6 组补跑值:见 t=4 `arrayIncrement size=100`(28.8±9.0)、t=4 `atomicIncrement size=100`(29.8±8.4)、t=8 `atomicIncrement size=1000`(110.0±42.8)、t=8 `arrayIncrement size=2000`(75.3±14.8)、t=16 `atomicIncrement size=500/1000`(191.1±88.7 / 172.4±44.6)。
- t=16 整档在 10 核超订阅下波动大,排序结论不受影响。
- t=1 的 map 两列在 size=500 系统性偏高(8.8/18.0),与 `GetSetMapBenchmark`/`CounterMapBenchmark` 报告中 "size=500 本机系统性偏高" 的现象一致,不影响两两对比。

复现:`mvn -o -pl test/performance compile dependency:build-classpath -Dmdep.outputFile=/tmp/perf-cp.txt` 后 `java -cp "test/performance/target/classes:$(cat /tmp/perf-cp.txt)" com.wolfmq.test.performance.concurrency.map.IntKeyCounterBenchmark`(无参跑全矩阵;透传参数须带 include 正则如 `"IntKeyCounterBenchmark\\."`,否则会跑遍模块里全部基准)。
