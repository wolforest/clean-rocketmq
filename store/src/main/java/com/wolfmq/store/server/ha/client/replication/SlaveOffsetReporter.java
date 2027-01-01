package com.wolfmq.store.server.ha.client.replication;

import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.server.store.api.CommitLogStore;
import com.wolfmq.store.server.ha.protocol.HAProtocol;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import lombok.extern.slf4j.Slf4j;

/**
 * reports the shard's max offset to the master (8-byte frames).
 * Only the client thread talks to the socket, so no locking is needed; the socket itself is
 * handed in on every call, it changes with every reconnect.
 */
@Slf4j
public class SlaveOffsetReporter {

    private final StoreConfig storeConfig;
    private final CommitLogStore commitLogStore;
    private final int shardId;
    private final ByteBuffer reportBuffer = ByteBuffer.allocate(HAProtocol.REPORT_SIZE);

    private long lastWriteTime = System.currentTimeMillis();
    /**
     * the offset reported last, -1 before the first report
     */
    private long reportedOffset = -1;

    public SlaveOffsetReporter(StoreConfig storeConfig, CommitLogStore commitLogStore, int shardId) {
        this.storeConfig = storeConfig;
        this.commitLogStore = commitLogStore;
        this.shardId = shardId;
    }

    /**
     * called on (re)connect: start from the shard's current max offset
     */
    public void reset() {
        reportedOffset = -1;
        lastWriteTime = System.currentTimeMillis();
        reportBuffer.clear();
    }

    public boolean isTimeToHeartbeat() {
        return System.currentTimeMillis() - lastWriteTime > storeConfig.getHaHeartbeatInterval();
    }

    /**
     * report when the shard's max offset is not what was reported last.
     */
    public boolean report(SocketChannel channel) {
        long maxOffset = commitLogStore.getMaxOffset(shardId);
        if (maxOffset == reportedOffset) {
            return true;
        }
        return report(channel, maxOffset);
    }

    /**
     * @param slaveMaxOffset encoded max offset of the shard
     * @return false when the report couldn't be written
     */
    public boolean report(SocketChannel channel, long slaveMaxOffset) {
        reportBuffer.position(0);
        reportBuffer.limit(HAProtocol.REPORT_SIZE);
        reportBuffer.putLong(slaveMaxOffset);
        reportBuffer.flip();

        for (int i = 0; i < 3 && reportBuffer.hasRemaining(); i++) {
            if (!writeChannel(channel, slaveMaxOffset)) {
                return false;
            }
        }

        if (reportBuffer.hasRemaining()) {
            log.error("shard {} report offset {} stuck, the socket send buffer is full",
                shardId, slaveMaxOffset);
            return false;
        }

        lastWriteTime = System.currentTimeMillis();
        reportedOffset = slaveMaxOffset;
        return true;
    }

    private boolean writeChannel(SocketChannel channel, long slaveMaxOffset) {
        try {
            channel.write(reportBuffer);
        } catch (IOException e) {
            log.error("shard {} report offset {} failed", shardId, slaveMaxOffset, e);
            return false;
        }

        return true;
    }
}
