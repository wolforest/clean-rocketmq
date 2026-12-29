package com.wolfmq.store.server.ha.server.shard;

import com.wolfmq.store.domain.offset.commitlog.OffsetCodec;
import com.wolfmq.store.server.ha.core.connection.HAConnection;
import java.util.concurrent.CopyOnWriteArrayList;
import lombok.Getter;

/**
 * master-side state of one commitLog shard: the connections of the shard's slaves and
 * how far they acknowledged. One slave holds exactly one connection per shard.
 */
public class HAShard {

    @Getter
    private final int shardId;
    @Getter
    private final OffsetCodec codec;

    private final CopyOnWriteArrayList<HAConnection> connections = new CopyOnWriteArrayList<>();

    public HAShard(int shardId, OffsetCodec codec) {
        this.shardId = shardId;
        this.codec = codec;
    }

    public void addConnection(HAConnection connection) {
        connections.add(connection);
    }

    public void removeConnection(HAConnection connection) {
        connections.remove(connection);
    }

    public int getConnectionCount() {
        return connections.size();
    }

    /**
     * whether one of the connected slaves acknowledged everything up to the encoded offset.
     * Only live connections count: once a slave disconnects its acknowledgement is worth nothing.
     */
    public boolean isReplicated(long encodedOffset) {
        for (HAConnection connection : connections) {
            if (connection.getSlaveAckOffset() >= encodedOffset) {
                return true;
            }
        }
        return false;
    }

    /**
     * called when data was appended to the shard, so that the transfer threads don't
     * have to wait for their next poll.
     */
    public void wakeupTransfers() {
        for (HAConnection connection : connections) {
            connection.wakeupTransfer();
        }
    }
}
