# offset 与 position：MQ 存储里的两种"位置"

> 名字是单位声明。当 offset 这个词同时装着单元下标、字节位置、编码值三种含义时，每一个 `long offset` 参数都是一次赌注。

写存储的人每天和两个数打交道：这条消息排在队列里的**第几个格位**，以及它落在文件里的**第几个字节**。RocketMQ、Kafka、wolfmq 都有这两个数，但很少有项目把它们的命名说清楚——同一个词 `offset`，在消费队列里指数组的第几格，在提交日志里指文件的第几字节。本文用一次真实的存储 bug 讲清这两种单位，然后给一条可以直接落地的命名规则。

<img src="/docs/article/img/concept/offset-position-units.png" alt="两种单位：逻辑 offset 与物理 position" />

## 一、两种单位

**ConsumeQueue 有两种单位。** 消费队列文件由定长单元组成——RocketMQ 固定 20 字节（commitLog 偏移 8B + 消息长度 4B + tag hash 8B），wolfmq 的 `unitSize` 可配、默认同样 20。于是同一个"位置"有两种数法：

- **逻辑下标**：第 N 个单元。消费者的拉取位点、`queueOffset`，说的都是它；
- **物理字节**：文件里的第 P 个字节，`P = N × 20`。读写 mmap、算文件内位置、跨文件定位，用的都是它。

**CommitLog 只有一种单位。** 消息变长，没有"格位"可言，从头到尾只有字节位置——而且这个字节位置同时是对外身份：文件名就是字节位置（`00000000000000004000` 表示该文件从全局第 4000 字节起），消息被消费者引用、被恢复逻辑定位，靠的都是这个数。冲突的根源就在这里：**CommitLog 把"物理位置"和"域身份"两种角色压在了同一个数上**，它没有资格和 ConsumeQueue 抢"offset 该指什么"，却又让 offset 这个词在两边看起来都能用。

## 二、歧义的真实代价

名字不带单位，错误就在比较符上发生。wolfmq 工作区里的真实案例：

- `ConsumeQueue.getMinOffset()` 返回第一个存活文件的**字节**偏移（4000），而 `get(long index)` 拿**下标**（200）和它比较——`200 < 4000`，整队列返回 null。恢复扫描据此把还有 100 个有效单元的文件判成"没有数据"，从磁盘上删掉。更麻烦的是它平时不发作：最老文件还在时 `minOffset = 0`，字节 0 恰好等于下标 0，比较"碰巧"正确——直到第一次清理过期文件。
- 同一个接口里，`getMaxOffset()` 返回下标、`getMinOffset()` 返回字节，一个家族两种单位，而这两个值都会下发到消费端当拉取位点。
- 还有三组同族异义：`MappedFile.setInsertOffset` 收全局字节、`setInsertPosition` 收文件内字节；`InsertResult.wroteOffset` 实际是文件内位置，名字却像全局值；`ConsumeQueue.get(long index)` 接口参数叫 `index`，实现参数叫 `offset`。

这类 bug 的共同点：编译器无感、单测难覆盖、review 全靠人脑记单位。

## 三、一条规则

判据只有一个——**这个值会不会被编码进消息、checkpoint 或对外 API**：

> - 会 → 叫 **offset**（编码前后都叫 offset：它是消息的域身份）；
> - 不会，只是文件或内存里的字节游标 → 叫 **position**。

<img src="/docs/article/img/concept/offset-position-boundary.png" alt="三层命名边界：存储层 position、编码边界、域层 offset" />

按这条判据，系统分三层，每层单位唯一：

| 层 | 单位 | 命名 | 例子 |
|---|---|---|---|
| 存储层（mmap 文件与字节流） | 字节 | position | `select(pos)`、`writePosition`、`getMinPosition()` |
| 编码边界（OffsetCodec） | 字节 ↔ 编码 | 边界两侧各叫各的 | `encode(position, shardId)` → `commitOffset` |
| 域层（消息、消费、checkpoint） | 逻辑 / 编码 | offset | `queueOffset`、`assignOffset`、`MessageBO.commitOffset` |

CommitLog 那个"一个数跨两层"的值由此有了准确描述：在存储层它是 `minPosition + insertPosition`（position），经 `encode` 编进消息后它是 `commitOffset`（offset）。同一个数，按所在层用不同的词。

配套六条约定：

1. `position` 只指字节位置，`offset` 只指逻辑序号与编码后的域身份；
2. 存储层里字节含义的 `*Offset*` 改名 `*Position*`（wolfmq 的影响面约 165 处主代码、322 处测试，**尚未实施**）；
3. `ConsumeQueue.getMinOffset()` 名字不变——它属于 offset 家族——语义改回单元下标；字节版留在存储层，叫 `getMinPosition()`；
4. 编码值永远叫 offset；`decode` 出来的局部变量在存储层内叫 position；
5. 名不副实的既有名一并纠正：`InsertResult.wroteOffset → wrotePosition`、`offsetToFileName → positionToFileName`（文件名编码的本来就是字节位置）；
6. 端点的含/排他口径见第五节：计数器与 checkpoint 存"用掉的"（含端点），对外 API 给"下一个"（排他）。

规则落地的直接收益：单位写进了名字。`getMinOffset` 若返回字节、`get(index)` 拿下标比较，review 时名字先报警——字节版的名字（`getMinPosition`）根本不该出现在单元下标的语境里。

## 四、RocketMQ 对照

RocketMQ 自己也面对这个问题，它的答案是**加词**，靠前缀和后缀消歧：

- 逻辑侧：`queueOffset`（MessageExt 上的单元下标）、`getMaxOffsetInQueue()` / `getMinOffsetInQueue()`（InQueue 后缀）；
- 物理侧：`wrotePosition` / `committedPosition` / `flushedPosition`（文件内 int）、`fileFromOffset`（文件名解析出的全局字节）、`commitLogOffset`（消息上的全局字节位置）、`maxPhysicOffset` 与 `phyOffset`（physic 前缀兜底，索引写入 `putKey(key, phyOffset)`）。

四个词加一套前缀纪律，读源码时词汇自洽；代价是 `physic` 这个独有拼写被固定下来，且一类位置仍有两个词可用（offset 与 phyOffset），命名时依然要做选择题。

<img src="/docs/article/img/concept/rocketmq-offset-naming.png" alt="RocketMQ 命名对照：逻辑侧与物理侧的词表" />

本文的规则是**减词**：把词汇收敛到 offset 与 position 两个，让单位写进名字。两条路线不冲突——读 RocketMQ 源码时做一个心译即可：`commitLogOffset` = 消息上的 position，`queueOffset` = 队列的 offset，`fileFromOffset` = 文件起点的 position。

wolfmq 已有零星对齐：`MessagePO.commitLogOffset` 与 RocketMQ 同名同义；`MessageBO.commitOffset` 是编码值，按第 4 条约定保持现名。

## 五、min 与 max：端点口径

名字能把单位写清楚，却写不清端点。`maxOffset` 有两种数法：最后写入的那个下标（含端点），和下一个可写的下标（排他）——差一。这根歧义轴不靠名字解决，靠口径约定：**存"用掉的"，给"下一个"**。

> - 计数器与 checkpoint 存**含端点**值：最后写入的下标，无记录用 −1；
> - 对外 API 给**排他**值：可读区间记作 [minOffset, maxOffset)，minOffset 是最小可读下标（含），maxOffset 是下一可写下标（排他），空队列为 0。

wolfmq 工作区的真实案例（2026-12-22，22 条恢复/拉取测试失败的共同根因）：`getMaxOffset()` 把计数器原样返回——计数器按"最后分配到"记数，空队列返回 −1、写满 5 条返回 4；恢复类又按另一种口径去读 checkpoint，写位置落在最后一个单元**上**，每次干净重启丢掉最后一个已写单元；扫描回写时再差一，此后每个新单元落错一格。三个方向、两种数法，同一个词。

换算只允许发生在固定的几处，中间层不出现裸的 +1/−1：

| 位置 | 职责 |
|---|---|
| 分配 | `assignOffset()` 只读，返回下一可写下标（计数器 + 1）；单元落盘后 `advanceQueueOffset(offset)` 把计数器推进到该下标 |
| 恢复 | `checkpoint 下标 × unitSize + unitSize` 定位终点，把 `终点 / unitSize - 1` 写回计数器 |
| 对外 API | `getMaxOffset()` 从磁盘算（`position / unitSize`） |

RocketMQ 的对照：两者同构——`QueueOffsetOperator` 的表注释写明 "NEXT Consume Queue Offset"，`assignQueueOffset` 只读返回下一可写，append 成功才 `increaseQueueOffset` 推进；`getMaxOffsetInQueue()` 从磁盘算（`mappedFileQueue.getMaxOffset() / CQ_STORE_UNIT_SIZE`）。wolfmq 一度让计数器、恢复与对外 API 各说各话（"最后分配到"/"下一个"/"最后写入"三种数法并存），代价就是上面那 22 条测试。

---

**基线说明**：文中命名规则为 2026-12-18 定稿的约定，代码尚未按此改名（第 2 条的 165 处属待办）；第五节端点口径为 2026-12-22 增补并已实施：`getMaxOffset()` 磁盘口径、`assignOffset()` 只读返回下一可写、单元落盘后 `advanceQueueOffset` 推进、恢复类按含端点口径换算（曾短暂尝试的全链路排他与持久化边界 ±1 翻译同日均被推翻，最终落在"计数器存含端点、API 给排他"）。第二节的 bug 案例来自当时的工作区，其中恢复类一处已修（未提交）。相关阅读：[命名约定与分层约定](../framework/naming-and-rules.md)。
