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

    int getConnectionCount();
    int getAcceptedCount();
}
