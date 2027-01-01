package com.wolfmq.store.server.ha.server.replication;

import cn.coderule.common.concurrent.thread.ServiceThread;
import cn.coderule.common.util.io.IOUtil;
import cn.coderule.common.util.net.NetworkUtil;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.store.server.ha.core.connection.HAConnection;
import com.wolfmq.store.server.ha.protocol.HAProtocol;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.SocketChannel;
import lombok.extern.slf4j.Slf4j;

/**
 * master-side report thread of an already bound connection: read the slave's offset
 * reports and feed the shard's progress, drop a connection that stops reporting for
 * haHouseKeepingInterval. The handshake happened in a HandshakeNegotiator before the
 * connection existed.
 * Whatever ends the receiver closes the connection.
 */
@Slf4j
public class SlaveOffsetReceiver extends ServiceThread {

    private static final int READ_MAX_BUFFER_SIZE = 1024 * 1024;
    /** a non-blocking read that returns 0 repeatedly means the socket is drained even though
     * the selector said ready: stop the slice instead of spinning on it */
    private static final int EMPTY_READS_BEFORE_YIELD = 3;
    /** bounded so the housekeeping check runs even while the slave says nothing */
    private static final int SELECT_TIMEOUT_MS = 1_000;

    private final HAConnection connection;
    private final StoreConfig storeConfig;

    private Selector selector;
    private final ByteBuffer readBuffer = ByteBuffer.allocate(READ_MAX_BUFFER_SIZE);
    /** how far the report scan advanced inside the buffer being filled; compact() keeps the rest */
    private int processPosition = 0;
    /** when the slave was last heard from, seeds the housekeeping check */
    private long lastReadTime = System.currentTimeMillis();

    public SlaveOffsetReceiver(HAConnection connection, StoreConfig storeConfig) {
        this.connection = connection;
        this.storeConfig = storeConfig;
        this.setDaemon(true);
    }

    @Override
    public String getServiceName() {
        return "HASlaveOffsetReceiver-" + connection.getClientAddress();
    }

    @Override
    public void run() {
        try {
            if (!registerForRead()) {
                return;
            }

            receive();
        } catch (Exception e) {
            log.error("{} ended with an exception", getServiceName(), e);
        } finally {
            releaseResources();
        }
    }

    private void releaseResources() {
        // the connection doesn't outlive the thread that reads it
        IOUtil.closeQuietly(selector);
        connection.close();
        log.info("{} ended, shard={}", getServiceName(), connection.getShardId());
    }

    private void receive() throws Exception {
        long housekeepingInterval = storeConfig.getHaHouseKeepingInterval();
        while (!isStopped() && !connection.isClosed()) {
            selector.select(SELECT_TIMEOUT_MS);
            if (!readReports()) {
                return;
            }

            long idle = System.currentTimeMillis() - lastReadTime;
            if (idle > housekeepingInterval) {
                log.warn("{} housekeeping: connection[{}] idle for {}ms, close it",
                    getServiceName(), connection.getClientAddress(), idle);
                return;
            }
        }
    }

    private boolean registerForRead() {
        try {
            selector = NetworkUtil.openSelector();
            connection.getSocketChannel().register(selector, SelectionKey.OP_READ);
            return true;
        } catch (Exception e) {
            log.error("{} register failed", getServiceName(), e);
            return false;
        }
    }

    /**
     * drain the socket for this slice: fixed 8-byte frames, each the slave's max offset.
     *
     * @return false when the connection is broken
     */
    private boolean readReports() {
        if (!drainSocket(connection.getSocketChannel())) {
            return false;
        }

        // keep the bytes that don't form a complete report yet
        readBuffer.position(processPosition);
        readBuffer.compact();
        processPosition = 0;
        return true;
    }

    /**
     * feed the connection every whole report the buffer holds now: it only ever reports its
     * max offset, so the last complete one is what matters
     */
    private void consumeReports() {
        int unread = readBuffer.position() - processPosition;
        if (unread < HAProtocol.REPORT_SIZE) {
            return;
        }

        processPosition += unread - unread % HAProtocol.REPORT_SIZE;
        connection.onSlaveAck(readBuffer.getLong(processPosition - HAProtocol.REPORT_SIZE));
    }

    /**
     * fill the buffer as long as it has room, feeding every complete report it holds
     *
     * @return false when the connection is broken
     */
    private boolean drainSocket(SocketChannel channel) {
        int emptyCount = 0;
        while (readBuffer.hasRemaining()) {
            int readSize = readChannel(channel);
            if (readSize < 0) {
                log.info("slave {} closed the connection", connection.getClientAddress());
                return false;
            }

            if (0 == readSize) {
                if (++emptyCount >= EMPTY_READS_BEFORE_YIELD) {
                    break;
                }
                continue;
            }

            lastReadTime = System.currentTimeMillis();
            consumeReports();
        }
        return true;
    }

    private int readChannel(SocketChannel channel) {
        try {
            return channel.read(readBuffer);
        } catch (IOException e) {
            log.error("{} read error", getServiceName(), e);
            return -1;
        }
    }
}
