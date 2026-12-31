package com.wolfmq.store.server.ha.client.replication;

import com.wolfmq.common.foundation.mmap.InsertResult;
import com.wolfmq.common.server.store.api.CommitLogStore;
import com.wolfmq.store.server.ha.core.monitor.FlowMonitor;
import com.wolfmq.store.server.ha.protocol.HAProtocol;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

/**
 * slave-side frame parser: reads transfer frames (header + body) from the master and
 * appends the bodies to the shard's commitLog at the offset the frame names.
 *
 * <p>the result of to append is checked, a failed append closes the connection;
 * the buffers are reset on reconnect, a half-received frame is dropped.
 * The socket is handed in on every call: it changes with every reconnect, the rest of the
 * collaborators are fixed for the life of the client.
 */
@Slf4j
public class CommitLogReceiver {

    private static final int MAX_READ_BUFFER_SIZE = 4 * 1024 * 1024;

    private final CommitLogStore commitLogStore;
    private final int shardId;
    private final FlowMonitor flowMonitor;
    private final SlaveOffsetReporter reporter;

    /**
     * when bytes were last read from the master, data or heartbeat: what the client's
     * housekeeping looks at
     */
    @Getter
    private long lastReadTime = System.currentTimeMillis();

    private int dispatchPosition = 0;
    private ByteBuffer readBuffer = ByteBuffer.allocate(MAX_READ_BUFFER_SIZE);
    private ByteBuffer backupBuffer = ByteBuffer.allocate(MAX_READ_BUFFER_SIZE);

    public CommitLogReceiver(CommitLogStore commitLogStore, int shardId,
                             FlowMonitor flowMonitor, SlaveOffsetReporter reporter) {
        this.commitLogStore = commitLogStore;
        this.shardId = shardId;
        this.flowMonitor = flowMonitor;
        this.reporter = reporter;
    }

    /**
     * called on (re)connect: drop whatever was half received
     */
    public void reset() {
        readBuffer = ByteBuffer.allocate(MAX_READ_BUFFER_SIZE);
        backupBuffer = ByteBuffer.allocate(MAX_READ_BUFFER_SIZE);
        dispatchPosition = 0;
        lastReadTime = System.currentTimeMillis();
    }

    /**
     * @return false when the connection is broken or the data can't be appended
     */
    public boolean receive(SocketChannel channel) throws IOException {
        return processReadEvent(channel);
    }

    private boolean processReadEvent(SocketChannel channel) {
        int emptyReadTimes = 0;

        while (this.readBuffer.hasRemaining()) {
            try {
                int readSize = channel.read(this.readBuffer);
                if (readSize > 0) {
                    flowMonitor.addTransferredByte(readSize);
                    emptyReadTimes = 0;

                    if (!this.dispatchReadRequest(channel)) {
                        return false;
                    }
                    this.lastReadTime = System.currentTimeMillis();
                } else if (0 == readSize) {
                    if (++emptyReadTimes >= 3) {
                        break;
                    }
                } else {
                    log.info("shard {}: master closed the connection", shardId);
                    return false;
                }
            } catch (IOException e) {
                log.info("shard {}: read error: {}", shardId, e.toString());
                return false;
            }
        }

        return true;
    }

    private boolean dispatchReadRequest(SocketChannel channel) {
        int readSocketPos = this.readBuffer.position();
        int headerSize = HAProtocol.TRANSFER_HEADER_SIZE;

        while (true) {
            int diff = this.readBuffer.position() - this.dispatchPosition;

            if (diff >= headerSize) {
                long masterOffset = this.readBuffer.getLong(this.dispatchPosition);
                int bodySize = this.readBuffer.getInt(this.dispatchPosition + 8);

                if (bodySize < 0 || bodySize > MAX_READ_BUFFER_SIZE - headerSize) {
                    log.error("shard {}: invalid frame, offset={}, bodySize={}", shardId, masterOffset, bodySize);
                    return false;
                }

                // bodySize 0 is a heartbeat
                if (diff >= headerSize + bodySize) {
                    if (bodySize > 0) {
                        int dataStart = this.dispatchPosition + headerSize;
                        if (!appendCommitLog(masterOffset, dataStart, bodySize)) {
                            return false;
                        }
                    }

                    this.readBuffer.position(readSocketPos);
                    this.dispatchPosition += headerSize + bodySize;

                    // acknowledge right after to append
                    if (!reporter.report(channel)) {
                        return false;
                    }
                    continue;
                }
            }

            cleanDirtyBuffer();
            break;
        }

        return true;
    }

    /**
     * append a frame's body to the shard's commitLog.
     * Visible for tests: it is the one decision of the reception path, a frame that can't be
     * appended ends the connection.
     *
     * @param masterOffset encoded offset the frame names
     * @param dataStart    start of the body in the read buffer
     * @param bodySize     size of the body
     * @return false when the frame must not or can not be appended
     */
    boolean appendCommitLog(long masterOffset, int dataStart, int bodySize) {
        long slaveMaxOffset = commitLogStore.getMaxOffset(shardId);
        if (masterOffset < slaveMaxOffset) {
            log.error("shard {}: master pushed offset {} behind the slave's max offset {}",
                shardId, masterOffset, slaveMaxOffset);
            return false;
        }
        if (masterOffset > slaveMaxOffset) {
            // the master rolled over the unwritten tail of a file written before end-of-file markers
            log.info("shard {}: master skipped from {} to {}", shardId, slaveMaxOffset, masterOffset);
        }

        InsertResult result;
        try {
            result = commitLogStore.insert(masterOffset, this.readBuffer.array(), dataStart, bodySize);
        } catch (RuntimeException e) {
            // an offset that isn't a valid encoded offset is refused by the store with an
            // exception: the frame can't be appended, which is what the caller has to know
            log.error("shard {}: append failed, masterOffset={}, slaveMaxOffset={}, bodySize={}",
                shardId, masterOffset, slaveMaxOffset, bodySize, e);
            return false;
        }
        if (null == result || !result.isSuccess()) {
            log.error("shard {}: append failed, masterOffset={}, slaveMaxOffset={}, bodySize={}",
                shardId, masterOffset, slaveMaxOffset, bodySize);
            return false;
        }

        return true;
    }

    /**
     * the read buffer is full: move what is not dispatched yet to the other buffer
     */
    private void cleanDirtyBuffer() {
        if (this.readBuffer.hasRemaining()) {
            return;
        }

        this.reallocateBuffer();
    }

    private void reallocateBuffer() {
        int remain = MAX_READ_BUFFER_SIZE - this.dispatchPosition;
        if (remain > 0) {
            this.readBuffer.position(this.dispatchPosition);

            this.backupBuffer.position(0);
            this.backupBuffer.limit(MAX_READ_BUFFER_SIZE);
            this.backupBuffer.put(this.readBuffer);
        }

        this.swapBuffer();

        this.readBuffer.position(remain);
        this.readBuffer.limit(MAX_READ_BUFFER_SIZE);
        this.dispatchPosition = 0;
    }

    private void swapBuffer() {
        ByteBuffer tmp = this.readBuffer;
        this.readBuffer = this.backupBuffer;
        this.backupBuffer = tmp;
    }
}
