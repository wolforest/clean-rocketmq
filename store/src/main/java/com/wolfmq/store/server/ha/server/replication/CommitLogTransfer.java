package com.wolfmq.store.server.ha.server.replication;

import cn.coderule.common.concurrent.thread.ServiceThread;
import cn.coderule.common.util.io.IOUtil;
import cn.coderule.common.util.net.NetworkUtil;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.foundation.mmap.SelectedMappedBuffer;
import com.wolfmq.common.server.store.api.CommitLogStore;
import com.wolfmq.store.domain.offset.commitlog.OffsetCodec;
import com.wolfmq.store.server.ha.core.monitor.FlowMonitor;
import com.wolfmq.store.server.ha.core.connection.HAConnection;
import com.wolfmq.store.server.ha.protocol.HAProtocol;
import com.wolfmq.store.server.ha.server.service.HandshakeReceipt;
import com.wolfmq.store.server.ha.server.shard.HAShard;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import lombok.extern.slf4j.Slf4j;

/**
 * master-side thread pushing one shard's commitLog to one slave.
 * Ported from RocketMQ WriteSocketService:
 * - the start offset comes from the handshake
 * - all offsets are encoded offsets, the file layout is left to CommitLogStore
 * - when caught up it waits for the write path to wake it up instead of polling
 * - an idle master sends a heartbeat every haHeartbeatInterval, so that the slave can tell
 *   it from a master that went silent
 * The flow monitor — the per-second transfer budget — is the transfer's own: it starts and
 * stops with the thread.
 */
@Slf4j
public class CommitLogTransfer extends ServiceThread {

    /**
     * how long to wait for new data when caught up, unless wakeup() is called by the write path
     */
    private static final long IDLE_WAIT_MS = 100;

    private final HAConnection connection;
    private final HAShard shard;
    private final StoreConfig storeConfig;
    private final CommitLogStore commitLogStore;
    private final FlowMonitor flowMonitor;
    private final OffsetCodec codec;
    private final int shardId;

    private final Selector selector;
    private final ByteBuffer headerBuffer = ByteBuffer.allocate(HAProtocol.TRANSFER_HEADER_SIZE);
    private SelectedMappedBuffer selectedBuffer;

    private boolean transferDone = true;
    /**
     * encoded offset the next frame starts from
     */
    private long nextTransferOffset;
    private long lastWriteTime = System.currentTimeMillis();
    private long lastFlowControlReportTime = System.currentTimeMillis();

    public CommitLogTransfer(
        HAConnection connection,
        HandshakeReceipt receipt,
        StoreConfig storeConfig,
        CommitLogStore commitLogStore
    ) throws IOException {
        this.connection = connection;
        this.shard = receipt.shard();
        this.shardId = shard.getShardId();
        this.codec = shard.getCodec();
        this.storeConfig = storeConfig;
        this.commitLogStore = commitLogStore;
        this.flowMonitor = new FlowMonitor(storeConfig);

        this.selector = NetworkUtil.openSelector();
        connection.getSocketChannel().register(selector, SelectionKey.OP_WRITE);
        this.setDaemon(true);

        this.nextTransferOffset = receipt.startOffset();

        // the shard wakes its transfers directly, the connection is not in the path
        shard.addTransfer(this);
    }

    @Override
    public String getServiceName() {
        return "HACommitLogTransfer-" + shardId + "-" + connection.getClientAddress();
    }

    @Override
    public void run() {
        log.info("{} started, transfer from {}", getServiceName(), nextTransferOffset);

        try {
            flowMonitor.start();
            while (!isStopped() && !connection.isClosed()) {
                selector.select(1000);

                if (!transferUnfinishedData()) {
                    continue;
                }
                transfer();
            }
        } catch (Exception e) {
            log.error("{} error", getServiceName(), e);
        } finally {
            releaseResources();
        }
    }

    private void releaseResources() {
        flowMonitor.shutdown(true);
        // the connection doesn't outlive the thread that writes it
        if (null != selectedBuffer) {
            selectedBuffer.release();
            selectedBuffer = null;
        }
        IOUtil.closeQuietly(selector);
        connection.close();
        // leave the shard's transfer list: the write path must not wake a dead thread
        shard.removeTransfer(this);
        log.info("{} ended at {}", getServiceName(), nextTransferOffset);
    }

    private void transfer() throws Exception {
        long maxOffset = commitLogStore.getMaxOffset(shardId);
        if (nextTransferOffset >= maxOffset) {
            // caught up
            await(IDLE_WAIT_MS);
            return;
        }

        if (closeIfDataExpired()) {
            return;
        }

        SelectedMappedBuffer result = commitLogStore.select(nextTransferOffset);
        if (null == result) {
            await(IDLE_WAIT_MS);
            return;
        }

        int size = calculateSize(result);
        if (size <= 0) {
            // flow control budget is used up for this second
            result.release();
            await(10);
            return;
        }

        sendFrame(result, size);
    }

    private int calculateSize(SelectedMappedBuffer result) {
        int size = result.getSize();
        if (size > storeConfig.getMaxHaTransferSize()) {
            size = storeConfig.getMaxHaTransferSize();
        }

        int availableSize = flowMonitor.getAvailableTransferByte();
        if (size <= availableSize) {
            return size;
        }

        reportFlowControl();
        return availableSize;
    }

    private void reportFlowControl() {
        long now = System.currentTimeMillis();
        if (now - lastFlowControlReportTime <= 1_000) {
            return;
        }
        lastFlowControlReportTime = now;

        log.warn("HA flow control, shard={}: max {}KB/s, current {}KB/s", shardId,
            flowMonitor.getMaxTransferBytePerSecond() / 1024,
            flowMonitor.getTransferredBytePerSecond() / 1024);
    }

    /**
     * finish a half-written frame, or send a heartbeat when idle.
     *
     * @return false if the frame is still not completely written
     */
    private boolean transferUnfinishedData() throws Exception {
        if (!this.transferDone) {
            this.transferDone = transferData();
            return this.transferDone;
        }

        long interval = System.currentTimeMillis() - lastWriteTime;
        if (interval <= storeConfig.getHaHeartbeatInterval()) {
            return true;
        }

        writeHeaderBuffer(this.nextTransferOffset, 0);
        this.transferDone = transferData();
        return this.transferDone;
    }

    private void writeHeaderBuffer(long offset, int size) {
        this.headerBuffer.position(0);
        this.headerBuffer.limit(HAProtocol.TRANSFER_HEADER_SIZE);
        this.headerBuffer.putLong(offset);
        this.headerBuffer.putInt(size);
        this.headerBuffer.flip();
    }

    private boolean transferData() throws Exception {
        writeHeader();

        if (null == this.selectedBuffer) {
            return !this.headerBuffer.hasRemaining();
        }

        writeBody();

        boolean result = !headerBuffer.hasRemaining()
            && !selectedBuffer.getByteBuffer().hasRemaining();

        releaseEmptyBuffer();

        return result;
    }

    private void releaseEmptyBuffer() {
        if (this.selectedBuffer.getByteBuffer().hasRemaining()) {
            return;
        }

        this.selectedBuffer.release();
        this.selectedBuffer = null;
    }

    private void writeHeader() throws Exception {
        int writeSizeZeroTimes = 0;
        while (this.headerBuffer.hasRemaining()) {
            int writeSize = this.socketChannelWrite(this.headerBuffer);
            if (writeSize > 0) {
                flowMonitor.addTransferredByte(writeSize);
                writeSizeZeroTimes = 0;
                this.lastWriteTime = System.currentTimeMillis();
            } else if (0 == writeSize) {
                if (++writeSizeZeroTimes >= 3) {
                    break;
                }
            } else {
                throw new Exception("ha master write header error < 0");
            }
        }
    }

    private void writeBody() throws Exception {
        int writeSizeZeroTimes = 0;
        if (this.headerBuffer.hasRemaining()) {
            return;
        }

        while (this.selectedBuffer.getByteBuffer().hasRemaining()) {
            int writeSize = this.socketChannelWrite(this.selectedBuffer.getByteBuffer());
            if (writeSize > 0) {
                flowMonitor.addTransferredByte(writeSize);
                writeSizeZeroTimes = 0;
                this.lastWriteTime = System.currentTimeMillis();
            } else if (0 == writeSize) {
                if (++writeSizeZeroTimes >= 3) {
                    break;
                }
            } else {
                throw new Exception("ha master write body error < 0");
            }
        }
    }

    private int socketChannelWrite(ByteBuffer buffer) throws IOException {
        return connection.getSocketChannel().write(buffer);
    }

    /**
     * the slave needs data the master already deleted: fail fast instead of hanging
     *
     * @return true when the connection was closed here
     */
    private boolean closeIfDataExpired() {
        long minOffset = commitLogStore.getMinOffset(shardId);
        if (nextTransferOffset >= minOffset) {
            return false;
        }
        log.error("slave {} of shard {} is behind the earliest offset the master holds: next={}, min={}",
            connection.getClientAddress(), shardId, nextTransferOffset, minOffset);
        connection.close();
        return true;
    }

    /**
     * frame the selected data and start pushing it: the header names the encoded offset,
     * the body travels through transferData until drained
     */
    private void sendFrame(SelectedMappedBuffer result, int size) throws Exception {
        long physicalStart = result.getStartOffset();
        long headerOffset = codec.encode(physicalStart);
        this.nextTransferOffset = codec.encode(physicalStart + size);
        result.getByteBuffer().limit(size);
        this.selectedBuffer = result;

        writeHeaderBuffer(headerOffset, size);
        this.transferDone = transferData();
    }
}
