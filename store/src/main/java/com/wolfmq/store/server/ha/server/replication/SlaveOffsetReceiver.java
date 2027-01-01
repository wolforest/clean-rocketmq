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
 * reports and record them on the connection as its acknowledged offset — the shard's
 * replication verdict reads that per-connection fact, this thread never touches the shard.
 * A connection that stops reporting for haHouseKeepingInterval is dropped. The handshake
 * happened in a HandshakeNegotiator before the connection existed.
 * Whatever ends the receiver closes the connection.
 */
@Slf4j
public class SlaveOffsetReceiver extends ServiceThread {

    /**
     * sized to what actually travels on this socket: the slave only ever sends 8-byte
     * reports, so this holds thousands of them at once. RocketMQ's ReadSocketService keeps
     * a 1MB buffer here — the size of a general-purpose socket reader, not of this frame —
     * and this class diverges from it deliberately
     */
    private static final int READ_MAX_BUFFER_SIZE = 64 * 1024;
    /** a non-blocking read that returns 0 repeatedly means the socket is drained even though
     * the selector said ready: stop the slice instead of spinning on it */
    private static final int EMPTY_READS_BEFORE_YIELD = 3;
    /** bounded so the housekeeping check runs even while the slave says nothing */
    private static final int SELECT_TIMEOUT_MS = 1_000;

    private final HAConnection connection;
    private final StoreConfig storeConfig;

    private Selector selector;
    private final ByteBuffer readBuffer = ByteBuffer.allocate(READ_MAX_BUFFER_SIZE);
    /**
     * how far the report scan has advanced inside readBuffer: the bytes before it are fed,
     * the bytes from it on are the not-yet-complete frame, kept by compact() for the next slice.
     * Invariant: it always sits on a multiple of REPORT_SIZE measured from the start of the
     * retained region — that is what makes the absolute getLong in consumeReports frame-aligned
     */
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
        return "HASlaveOffsetReceiver-" + connection.getShardId() + "-" + connection.getClientAddress();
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
     * one slice of the reception loop: drain what the socket holds now, then compact the
     * bytes that don't form a complete report yet to the front of the buffer for the next
     * slice — the partial frame survives at position 0 and processPosition returns to 0.
     *
     * @return false when the connection is no longer readable (see {@link #drainSocket});
     *         a half-received frame is not a failure, it simply waits for the next slice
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
     * feed the connection the last complete report the buffer holds now: every report
     * carries the slave's monotonic max offset, so the last one supersedes the others and
     * the skipped ones need no replay. processPosition snaps to the end of that whole frame;
     * a trailing partial frame stays put for the next slice.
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
     * fill the buffer as long as it has room, feeding every complete report it holds.
     * The two unreadable outcomes are reported apart: EOF is the slave closing its side
     * (info, the truth); an IOException while the connection is already closed here is the
     * routine teardown tripped over (the transfer thread ending, a server shutdown — the
     * socket is closed first, this read simply notices), not an error either.
     *
     * @return false when the connection is no longer readable
     */
    private boolean drainSocket(SocketChannel channel) {
        int emptyCount = 0;
        while (readBuffer.hasRemaining()) {
            int readSize;
            try {
                readSize = channel.read(readBuffer);
            } catch (IOException e) {
                logUnreadable(e);
                return false;
            }

            if (readSize < 0) {
                // EOF: the slave closed its side; reports already in the reception buffer
                // were drained by the iterations before this one, nothing is lost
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

    private void logUnreadable(IOException e) {
        if (connection.isClosed()) {
            log.info("{} stopped reading, the connection was closed here first: {}",
                getServiceName(), e.toString());
            return;
        }
        log.error("{} read error", getServiceName(), e);
    }
}
