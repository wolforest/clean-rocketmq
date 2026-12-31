package com.wolfmq.store.server.ha.server.shard;

import com.wolfmq.store.domain.offset.commitlog.OffsetCodec;
import com.wolfmq.store.server.ha.server.replication.CommitLogTransfer;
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
    /** the transfer threads of the live connections: the write path wakes them through here */
    private final CopyOnWriteArrayList<CommitLogTransfer> transfers = new CopyOnWriteArrayList<>();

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
     * a transfer thread registers itself when built and leaves when its thread ends:
     * waking the shard's transfers goes through this list, not through the connections
     */
    public void addTransfer(CommitLogTransfer transfer) {
        transfers.add(transfer);
    }

    public void removeTransfer(CommitLogTransfer transfer) {
        transfers.remove(transfer);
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
     * data was appended to the shard: wake the transfer threads so the next frame goes
     * out now instead of at their next poll.
     */
    public void wakeupTransfers() {
        for (CommitLogTransfer transfer : transfers) {
            transfer.wakeup();
        }
    }

    public long encode(long offset) {
        return codec.encode(offset);
    }

    public long decode(long offset) {
        return codec.decode(offset);
    }

    public int shardIdOf(long offset) {
        return codec.shardIdOf(offset);
    }
}
