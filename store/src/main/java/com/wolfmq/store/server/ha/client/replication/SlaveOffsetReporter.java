package com.wolfmq.store.server.ha.client.replication;

import com.wolfmq.store.server.ha.client.DefaultHAClient;
import com.wolfmq.store.server.ha.protocol.HAProtocol;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import lombok.extern.slf4j.Slf4j;

/**
 * reports the shard's max offset to the master (8-byte frames).
 * Only the client thread talks to the socket, so no locking is needed.
 */
@Slf4j
public class SlaveOffsetReporter {

    private final DefaultHAClient client;
    private final ByteBuffer reportBuffer = ByteBuffer.allocate(HAProtocol.REPORT_SIZE);

    private long lastWriteTime = System.currentTimeMillis();
    /**
     * the offset reported last, -1 before the first report
     */
    private long reportedOffset = -1;

    public SlaveOffsetReporter(DefaultHAClient client) {
        this.client = client;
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
        return System.currentTimeMillis() - lastWriteTime
            > client.getStoreConfig().getHaHeartbeatInterval();
    }

    /**
     * report when the shard's max offset is not what was reported last.
     */
    public boolean report() {
        long maxOffset = client.getCommitLogStore().getMaxOffset(client.getShardId());
        if (maxOffset == reportedOffset) {
            return true;
        }
        return report(maxOffset);
    }

    /**
     * @param slaveMaxOffset encoded max offset of the shard
     * @return false when the report couldn't be written
     */
    public boolean report(long slaveMaxOffset) {
        reportBuffer.position(0);
        reportBuffer.limit(HAProtocol.REPORT_SIZE);
        reportBuffer.putLong(slaveMaxOffset).flip();

        SocketChannel channel = client.getSocketChannel();
        for (int i = 0; i < 3 && reportBuffer.hasRemaining(); i++) {
            try {
                channel.write(reportBuffer);
            } catch (IOException e) {
                log.error("shard {} report offset {} failed", client.getShardId(), slaveMaxOffset, e);
                return false;
            }
        }

        if (reportBuffer.hasRemaining()) {
            log.error("shard {} report offset {} stuck, the socket send buffer is full",
                client.getShardId(), slaveMaxOffset);
            return false;
        }

        lastWriteTime = System.currentTimeMillis();
        reportedOffset = slaveMaxOffset;
        return true;
    }
}
