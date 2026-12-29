package com.wolfmq.store.server.ha.core.connection;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import lombok.Getter;

/**
 * every live master/slave connection of the HA server, whatever shard it serves.
 * The accept loop, the receiver threads and the transfer threads add and remove connections
 * concurrently.
 */
@Getter
public class ConnectionPool {

    private final List<HAConnection> connectionList = new CopyOnWriteArrayList<>();

    public void addConnection(HAConnection connection) {
        connectionList.add(connection);
    }

    public void removeConnection(HAConnection connection) {
        connectionList.remove(connection);
    }

    /**
     * close every live connection. Safe against concurrent add/remove — the list is a
     * CopyOnWriteArrayList, so the loop runs over a snapshot — and against double-closing:
     * each connection's close is a CAS, the second call is a no-op.
     */
    public void closeAllConnections() {
        for (HAConnection connection : connectionList) {
            connection.close();
        }
    }

    public int getConnectionCount() {
        return connectionList.size();
    }

    /**
     * @return the master itself plus the slaves that are not too far behind it
     */
    public int countHealthyConnection(long masterOffset) {
        int count = 1;
        for (HAConnection connection : connectionList) {
            if (connection.isSlaveHealthy(masterOffset)) {
                count++;
            }
        }

        return count;
    }
}
