package com.wolfmq.store.domain.commitlog.file.flush.flusher;

import com.wolfmq.common.config.store.CommitConfig;
import com.wolfmq.common.domain.offset.QueueProgress;
import com.wolfmq.common.domain.offset.commitlog.OffsetCodec;
import com.wolfmq.common.foundation.mmap.MappedFileQueue;
import com.wolfmq.store.domain.commitlog.file.FileCommitLog;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class IntervalFlusher extends Flusher {
    private static final long FLUSH_JOIN_TIME = 5 * 60 * 1000;

    private final CommitConfig commitConfig;
    private final MappedFileQueue fileQueue;
    private final OffsetCodec offsetCodec;
    private final QueueProgress queueProgress;

    private long lastFlushTime = 0;

    public IntervalFlusher(FileCommitLog commitLog, QueueProgress queueProgress) {
        this.commitConfig = commitLog.getCommitConfig();
        this.fileQueue = commitLog.getMappedFileQueue();
        this.offsetCodec = commitLog.getOffsetCodec();
        this.queueProgress = queueProgress;
    }

    @Override
    public String getServiceName() {
        return IntervalFlusher.class.getSimpleName();
    }

    @Override
    public long getJoinTime() {
        return FLUSH_JOIN_TIME;
    }

    @Override
    public void run() {
        while (!this.isStopped()) {
            flush();
        }

        // ensure flush before exit
        forceFlush();
    }

    private void forceFlush() {
        boolean result = false;
        for (int i = 0; i < RETRY_TIMES && !result; i++) {

            result = fileQueue.flush(0);

            String status = result ? "OK" : "Not OK";
            log.info("{} service shutdown, retry {} times {}", getServiceName(), i + 1, status);
        }

        writeCheckpoint();
    }

    private void flush() {
        try {
            sleepOrWait();

            int minFlushPages = getMinFlushPages();
            fileQueue.flush(minFlushPages);

            if (0 == minFlushPages && fileQueue.getFlushPosition() > 0) {
                writeCheckpoint();
            }
        } catch (Exception e) {
            log.warn("{} service run flush error", getServiceName(), e);
        }
    }

    private void writeCheckpoint() {
        long flushOffset = offsetCodec.encode(
            fileQueue.getFlushPosition()
        );

        queueProgress.updateCommitOffset(flushOffset);
    }

    private void sleepOrWait() throws InterruptedException {
        int interval = commitConfig.getFlushInterval();
        if (commitConfig.isEnableFlushSleep()) {
            Thread.sleep(interval);
        } else {
            await(interval);
        }
    }

    private int getMinFlushPages() {
        int minFlushPages = commitConfig.getMinFlushPages();

        long now = System.currentTimeMillis();
        if (now - lastFlushTime >= commitConfig.getThroughFlushInterval()) {
            lastFlushTime = now;
            minFlushPages = 0;
        }

        return minFlushPages;
    }



}
