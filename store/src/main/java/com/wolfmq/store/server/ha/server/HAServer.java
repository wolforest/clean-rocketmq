package com.wolfmq.store.server.ha.server;

import cn.coderule.common.arch.component.Lifecycle;
import com.wolfmq.store.server.ha.core.connection.HAConnection;
import java.util.List;

/**
 * master side of HA: one listen port for every commitLog shard, so the registry keeps
 * publishing a single haAddress. The shard of a connection is learned from the slave's handshake.
 */
public interface HAServer extends Lifecycle {
    /**
     * every live connection, whatever shard it serves
     */
    List<HAConnection> getConnectionList();

    /**
     * data was appended to the shard: wake the transfer threads of the shard's connections.
     * Called by the write path, without it the transfers only start on their next poll.
     */
    void wakeupTransfers(int shardId);

    /**
     * whether a slave of the shard acknowledged everything up to the encoded offset
     */
    boolean isReplicated(int shardId, long encodedOffset);
}
