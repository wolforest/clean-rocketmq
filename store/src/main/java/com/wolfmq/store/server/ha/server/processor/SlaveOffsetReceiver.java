package com.wolfmq.store.server.ha.server.processor;

import cn.coderule.common.concurrent.thread.ServiceThread;
import cn.coderule.common.util.io.IOUtil;
import cn.coderule.common.util.net.NetworkUtil;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.store.server.ha.core.connection.DefaultHAConnection;
import com.wolfmq.store.server.ha.protocol.HAProtocol;
import com.wolfmq.store.server.ha.protocol.Handshake;
import com.wolfmq.store.server.ha.protocol.HandshakeAck;
import com.wolfmq.store.server.ha.protocol.HandshakeResult;
import com.wolfmq.store.server.ha.protocol.HandshakeStatus;
import com.wolfmq.store.server.ha.server.DefaultHAServer;
import com.wolfmq.store.server.ha.server.service.HandshakeService;
import com.wolfmq.store.server.ha.server.shard.ShardRegistry;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.SocketChannel;
import lombok.extern.slf4j.Slf4j;

/**
 * master-side thread of a connection:
 * <ol>
 *   <li>do the handshake, bounded by a timeout, and bind the connection to its shard</li>
 *   <li>read the slave's offset reports and feed the shard's progress, drop a slave that
 *       stops reporting for haHouseKeepingInterval</li>
 * </ol>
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

    private final DefaultHAConnection connection;
    private final HandshakeService handshakeService;
    private final ShardRegistry shardRegistry;
    private final StoreConfig storeConfig;

    private Selector selector;
    private final ByteBuffer readBuffer = ByteBuffer.allocate(READ_MAX_BUFFER_SIZE);
    /** how far the report scan advanced inside the buffer being filled; compact() keeps the rest */
    private int processPosition = 0;
    /** when the slave was last heard from, seeds the housekeeping check */
    private long lastReadTime = System.currentTimeMillis();

    public SlaveOffsetReceiver(DefaultHAConnection connection) {
        this.connection = connection;
        // the server is only unpacked here, it is not kept: the receiver works with the
        // services the handshake and the shard table actually are
        DefaultHAServer server = connection.getServer();
        this.handshakeService = server.getHandshakeService();
        this.shardRegistry = server.getShardRegistry();
        this.storeConfig = server.getStoreConfig();
        this.setDaemon(true);
    }

    @Override
    public String getServiceName() {
        return "HASlaveOffsetReceiver-" + connection.getClientAddress();
    }

    @Override
    public void run() {
        try {
            receive();
        } catch (Exception e) {
            log.error("{} ended with an exception", getServiceName(), e);
        } finally {
            // the connection doesn't outlive the thread that reads it
            IOUtil.closeQuietly(selector);
            connection.close();
            log.info("{} ended, shard={}", getServiceName(), connection.getShardId());
        }
    }

    private void receive() throws Exception {
        if (!handshake()) {
            return;
        }
        if (!registerForRead()) {
            return;
        }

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
            selector = Selector.open();
            connection.getSocketChannel().register(selector, SelectionKey.OP_READ);
            return true;
        } catch (Exception e) {
            log.error("{} register failed", getServiceName(), e);
            return false;
        }
    }

    /**
     * read the slave's handshake, validate it and answer with an ack. A rejected slave gets the
     * ack with the reason, so that it can fail fast with a clear message.
     *
     * @return whether the connection was bound to a shard
     */
    private boolean handshake() {
        SocketChannel channel = connection.getSocketChannel();
        int timeoutMs = HAProtocol.HANDSHAKE_TIMEOUT_MS;
        long deadline = System.currentTimeMillis() + timeoutMs;

        ByteBuffer buffer = ByteBuffer.allocate(HAProtocol.HANDSHAKE_SIZE);
        if (!NetworkUtil.readFully(channel, buffer, deadline)) {
            handshakeService.record(HandshakeStatus.INVALID_HANDSHAKE);
            log.warn("handshake with {} failed: no complete handshake in {}ms",
                connection.getClientAddress(), timeoutMs);
            // nothing was decoded: there is no handshake to answer
            return false;
        }
        buffer.flip();

        Handshake handshake = HAProtocol.decodeHandshake(buffer);
        HandshakeResult result = null == handshake
            ? HandshakeResult.reject(HandshakeStatus.INVALID_HANDSHAKE)
            : handshakeService.validate(handshake);
        handshakeService.record(result.status());

        HandshakeAck ack = handshakeService.buildAck(handshake, result);
        NetworkUtil.writeFully(channel, HAProtocol.encodeHandshakeAck(ack), deadline);

        if (result.status() != HandshakeStatus.OK) {
            logRejected(result, handshake, ack);
            return false;
        }
        return bindToShard(result, handshake);
    }

    /** why the slave was refused, with both sides' held ranges for the diagnosis */
    private void logRejected(HandshakeResult result, Handshake handshake, HandshakeAck ack) {
        log.error("slave {} rejected: status={}, shard={}, slaveMaxOffset={}, master[min={}, max={}]",
            connection.getClientAddress(), result.status(),
            null == handshake ? -1 : handshake.shardId(),
            null == handshake ? -1 : handshake.slaveMaxOffset(),
            ack.masterMinOffset(), ack.masterMaxOffset());
    }

    /** the handshake went through: the connection joins its shard and the transfer starts */
    private boolean bindToShard(HandshakeResult result, Handshake handshake) {
        int shardId = handshake.shardId();

        // the channel is non-blocking since accept: the handshake IO bounds itself with a selector
        try {
            connection.bind(shardRegistry.getShard(shardId), handshake.slaveMaxOffset(), result.startOffset());
        } catch (Exception e) {
            log.error("start transfer to {} failed", connection.getClientAddress(), e);
            return false;
        }

        lastReadTime = System.currentTimeMillis();
        log.info("slave {} handshake: shard={}, slaveMaxOffset={}, transfer from {}",
            connection.getClientAddress(), shardId, handshake.slaveMaxOffset(), result.startOffset());
        return true;
    }

    /**
     * drain the socket for this slice: fixed 8-byte frames, each the slave's max offset.
     *
     * @return false when the connection is broken
     */
    private boolean readReports() {
        SocketChannel channel = connection.getSocketChannel();
        int emptyCount = 0;

        // fill the buffer as long as it has room, then hand the leftovers to the next slice
        while (readBuffer.hasRemaining()) {
            int readSize;
            try {
                readSize = channel.read(readBuffer);
            } catch (IOException e) {
                log.error("{} read error", getServiceName(), e);
                return false;
            }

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
}
