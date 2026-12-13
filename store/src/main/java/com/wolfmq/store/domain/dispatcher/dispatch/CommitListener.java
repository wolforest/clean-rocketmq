package com.wolfmq.store.domain.dispatcher.dispatch;

import cn.coderule.common.lang.concurrent.thread.ServiceThread;
import cn.coderule.common.util.lang.ThreadUtil;
import com.wolfmq.common.config.store.CommitConfig;
import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.domain.commitlog.dispatch.CommitEvent;
import com.wolfmq.common.domain.commitlog.CommitLog;
import com.wolfmq.common.domain.offset.QueueProgress;
import com.wolfmq.store.domain.commitlog.file.FileCommitLog;
import com.wolfmq.store.domain.dispatcher.CommitHandlerManager;
import com.wolfmq.common.foundation.mmap.SelectedMappedBuffer;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicLong;
import lombok.extern.slf4j.Slf4j;

/**
 * Commit Dispatcher
 *
 * <p>one dispatcher thread per commitLog shard: reads events from its shard's
 * commitlog in commitlog order and dispatches them synchronously to the
 * CommitHandlerManager, so the per-shard event order is preserved by the
 * thread model and the monotonic queue-commitOffset watermark never drops
 * in-flight events.
 *
 * <p>events are read in batches: one buffer per mapped file, decoded record
 * by record, so a backlog is drained without a pause between records.
 *
 * @renamed from CommitEventListener to CommitListener, then to CommitDispatcher
 *           when the shared dispatch queue was removed
 */
@Slf4j
public class CommitListener extends ServiceThread {
    private final CommitConfig commitConfig;
    private final FileCommitLog commitLog;
    private final CommitHandlerManager handlerManager;
    private final QueueProgress queueProgress;

    private final AtomicLong dispatchedOffset = new AtomicLong(-1L);

    /** offset of the last zero-progress batch that was reported, -1 when none */
    private long stalledOffset = -1L;

    public CommitListener(
        CommitHandlerManager handlerManager,
        CommitLog commitLog,
        QueueProgress queueProgress,
        CommitConfig commitConfig
    ) {
        this.handlerManager = handlerManager;
        this.commitLog = (FileCommitLog) commitLog;
        this.queueProgress = queueProgress;
        this.commitConfig = commitConfig;

        initDispatchedOffset();
    }

    @Override
    public String getServiceName() {
        return CommitListener.class.getSimpleName() + "-" + commitLog.getShardId();
    }

    @Override
    public void run() {
        log.info("{} service started", this.getServiceName());

        while (!this.isStopped()) {
            try {
                if (!hasNewEvent()) {
                    await(commitConfig.getDispatchInterval());
                    continue;
                }

                this.dispatch();

                ThreadUtil.sleep(1);
            } catch (Exception e) {
                log.error("{} service has exception. ", this.getServiceName(), e);
            }
        }

        log.info("{} service end", this.getServiceName());
    }

    @Override
    public void shutdown() throws Exception {
        long dispatchedOffset = this.commitLog.getOffsetCodec()
            .encode(this.dispatchedOffset.get());
        queueProgress.updateDispatchedOffset(commitLog.getShardId(), dispatchedOffset);

        this.shutdown(false);
    }

    public long getDispatchedOffset() {
        return dispatchedOffset.get();
    }

    public void setDispatchedOffset(long value) {
        this.dispatchedOffset.set(value);
    }

    public long increaseDispatchedOffset(long delta) {
        return this.dispatchedOffset.addAndGet(delta);
    }

    private void dispatch() {
        long offset = this.dispatchedOffset.get();
        SelectedMappedBuffer buffer = commitLog.selectBuffer(offset);
        if (null == buffer) {
            log.error("[BUG]CommitLog recover offset not available for dispatched offset: {}", offset);
            return;
        }

        long start = offset;
        try {
            ByteBuffer byteBuffer = buffer.getByteBuffer();
            MessageBO messageBO;

            while (!this.isStopped() && null != (messageBO = commitLog.select(byteBuffer))) {
                if (messageBO.isEndOfFile()) {
                    this.rollToNextFile(offset);
                    return;
                }

                // corrupted: keep the offset and retry from here next round
                if (messageBO.getMessageLength() <= 0) {
                    break;
                }

                if (messageBO.isValid()) {
                    this.handlerManager.handle(CommitEvent.of(messageBO));
                }

                // a half message is skipped by its stored size
                offset += messageBO.getMessageLength();
                this.dispatchedOffset.set(offset);
            }
        } finally {
            buffer.release();
        }

        if (!this.isStopped() && offset == start) {
            this.warnStallOnce(offset);
        }
    }

    private void rollToNextFile(long offset) {
        int fileSize = commitConfig.getFileSize();

        // current mappedFile's startOffset:
        // offset - offset % fileSize
        long nextFileOffset = offset - offset % fileSize + fileSize;

        if (nextFileOffset <= commitLog.getMaxOffset()) {
            this.dispatchedOffset.set(nextFileOffset);
        }
    }

    private void warnStallOnce(long offset) {
        if (offset == stalledOffset) {
            return;
        }

        this.stalledOffset = offset;
        log.warn("no dispatchable record at the offset, shardId={}, dispatchedOffset={}, maxOffset={}",
            commitLog.getShardId(), offset, commitLog.getMaxOffset());
    }

    private void initDispatchedOffset() {
        Long checkpointOffset = queueProgress.getDispatchedOffset(commitLog.getShardId());

        if (null != checkpointOffset && checkpointOffset > -1) {
            long offset = commitLog.getOffsetCodec()
                .decode(checkpointOffset);

            offset = validateDispatchedOffset(offset);
            this.dispatchedOffset.set(offset);
            return;
        }

        this.dispatchedOffset.set(commitLog.getMinOffset());
    }

    private long validateDispatchedOffset(long offset) {
        long minOffset = commitLog.getMinOffset();
        long maxOffset = commitLog.getMaxOffset();

        if (offset > maxOffset) {
            log.error("[BUG] dispatched offset is larger than commitLog maxOffset. shardId={}, dispatchedOffset={}, maxOffset={}",
                commitLog.getShardId(), offset, maxOffset);
            return maxOffset;
        }

        if (offset < minOffset) {
            log.warn("dispatched offset is smaller than commitLog minOffset. shardId={}, dispatchedOffset={}, minOffset={}",
                commitLog.getShardId(), offset, minOffset);
            return minOffset;
        }

        return offset;
    }

    private boolean hasNewEvent() {
        if (dispatchedOffset.get() < 0) {
            return false;
        }

        long maxOffset = commitLog.getMaxOffset();
        return this.dispatchedOffset.get() < maxOffset;
    }
}
