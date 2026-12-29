package com.wolfmq.store.server.ha.client;

import cn.coderule.common.arch.component.Lifecycle;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.config.store.CommitConfig;
import com.wolfmq.common.server.store.api.CommitLogStore;
import com.wolfmq.store.server.ha.core.connection.ConnectionState;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

/**
 * the slave side of HA: one client (i.e. one connection) per shard, all pointing to the
 * same master HA address.
 */
@Slf4j
public class HAClientGroup implements Lifecycle {

    @Getter
    private final List<DefaultHAClient> clients;

    public HAClientGroup(StoreConfig storeConfig, CommitLogStore commitLogStore) {
        CommitConfig commitConfig = storeConfig.getCommit();

        // one client per shard the slave's store has. maxShardingNumber is only the base offsets
        // are encoded with: the master serves shardingNumber shards and rejects the rest.
        int shardingNumber = commitConfig.getShardingNumber();
        int maxShardingNumber = commitConfig.getMaxShardingNumber();
        this.clients = new ArrayList<>(shardingNumber);

        for (int shardId = 0; shardId < shardingNumber; shardId++) {
            clients.add(
                new DefaultHAClient(storeConfig, commitLogStore, shardId, maxShardingNumber)
            );
        }
    }

    @Override
    public void start() throws Exception {
        for (DefaultHAClient client : clients) {
            client.start();
        }
    }

    @Override
    public void shutdown() throws Exception {
        for (DefaultHAClient client : clients) {
            try {
                client.shutdown();
            } catch (Exception e) {
                log.warn("shutdown HA client of shard {} failed", client.getShardId(), e);
            }
        }
    }

    public DefaultHAClient getClient(int shardId) {
        return clients.get(shardId);
    }

    /**
     * @return number of shards whose connection is in TRANSFER state
     */
    public int connectedCount() {
        int count = 0;
        for (DefaultHAClient client : clients) {
            if (client.getConnectionState() == ConnectionState.TRANSFER) {
                count++;
            }
        }
        return count;
    }

    /**
     * every client looks for the master right away, e.g. after its HA address changed
     */
    public void wakeup() {
        clients.forEach(DefaultHAClient::wakeup);
    }
}
