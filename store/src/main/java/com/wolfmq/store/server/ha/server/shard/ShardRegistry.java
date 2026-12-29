package com.wolfmq.store.server.ha.server.shard;

import com.wolfmq.common.config.store.CommitConfig;
import com.wolfmq.store.domain.offset.commitlog.OffsetCodec;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;

/**
 * the master's shard table: one HAShard per commitLog shard, built once from the store
 * config. Everything that resolves a shardId — connection binding, transfer wakeup,
 * replication checks — goes through it.
 */
public class ShardRegistry {

    @Getter
    private final int maxShardingNumber;
    private final List<HAShard> shards;

    public ShardRegistry(CommitConfig commitConfig) {
        this.maxShardingNumber = commitConfig.getMaxShardingNumber();
        this.shards = initShards(commitConfig.getShardingNumber());
    }

    public HAShard getShard(int shardId) {
        return shards.get(shardId);
    }

    public int getShardCount() {
        return shards.size();
    }

    /**
     * data was appended to the shard: wake the transfer threads of the shard's connections
     */
    public void wakeupTransfers(int shardId) {
        shards.get(shardId).wakeupTransfers();
    }

    /**
     * whether a slave of the shard acknowledged everything up to the encoded offset
     */
    public boolean isReplicated(int shardId, long encodedOffset) {
        return shards.get(shardId).isReplicated(encodedOffset);
    }

    private List<HAShard> initShards(int shardingNumber) {
        List<HAShard> shardList = new ArrayList<>(shardingNumber);

        for (int shardId = 0; shardId < shardingNumber; shardId++) {
            OffsetCodec codec = new OffsetCodec(shardId, maxShardingNumber);
            HAShard shard = new HAShard(shardId, codec);
            shardList.add(shard);
        }

        return shardList;
    }
}
