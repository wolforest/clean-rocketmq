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
 * @renamed from CommitEventListener to CommitListener, then to CommitDispatcher
 *           when the shared dispatch queue was removed
 */
@Slf4j
public class CommitDispatcher extends ServiceThread {
    private final CommitConfig commitConfig;
    private final FileCommitLog commitLog;
    private final CommitHandlerManager handlerManager;
    private final QueueProgress queueProgress;

    private final AtomicLong dispatchedOffset = new AtomicLong(-1L);

    /** start time of the consecutive blank reads at the current offset, -1 means no blank */
    private volatile long blankSince = -1L;
    private static final long BLANK_MAX_WAIT_MS = 10_000L;

    public CommitDispatcher(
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
        return CommitDispatcher.class.getSimpleName() + "-" + commitLog.getShardId();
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
        MessageBO messageBO = commitLog.select(offset);
        if (!isValid(messageBO)) {
            this.handleInvalidMessage(offset, messageBO);
            return;
        }

        CommitEvent event = CommitEvent.of(messageBO);
        this.handlerManager.handle(event);

        this.dispatchedOffset.addAndGet(messageBO.getMessageLength());
        this.blankSince = -1L;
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

    /**
     * the restored offset may be inconsistent with the commitlog files after
     * an abnormal shutdown, clamp it into [minOffset, maxOffset] to avoid
     * dispatching beyond the write frontier.
     */
    private long validateDispatchedOffset(long offset) {
        long minOffset = commitLog.getMinOffset();
        long maxOffset = commitLog.getMaxOffset();

        if (offset > maxOffset) {
            log.error("[BUG] dispatched offset is larger than commitLog maxOffset, clamp it. shardId={}, dispatchedOffset={}, maxOffset={}",
                commitLog.getShardId(), offset, maxOffset);
            return maxOffset;
        }

        if (offset < minOffset) {
            log.warn("dispatched offset is smaller than commitLog minOffset, the commitlog has expired. shardId={}, dispatchedOffset={}, minOffset={}",
                commitLog.getShardId(), offset, minOffset);
            return minOffset;
        }

        return offset;
    }


    /**
     * never get stuck on an invalid record: wait for blank regions (records not
     * written yet), skip dirty data otherwise. the stall on a single offset is
     * fatal to the whole shard, see e2e PubSubTest consume-stall incident.
     */
    private void handleInvalidMessage(long offset, MessageBO messageBO) {
        long maxOffset = commitLog.getMaxOffset();

        // caught up with the write frontier: nothing to skip, wait for new records
        if (offset >= maxOffset) {
            return;
        }

        // blank region: the pre-allocated file is zero there, records not written yet
        if (messageBO.isBlank()) {
            if (!isBlankExpired()) {
                return;
            }

            log.error("[BUG] dispatch to blank region for {} ms, try to skip the dirty data. shardId={}, offset={}, maxOffset={}",
                BLANK_MAX_WAIT_MS, commitLog.getShardId(), offset, maxOffset);
        }

        Long nextOffset = commitLog.findNextMessageOffset(offset);
        log.error("[BUG] dispatch to invalid message, skip the dirty data. shardId={}, fromOffset={}, nextOffset={}, maxOffset={}, messageBO={}",
            commitLog.getShardId(), offset, nextOffset, maxOffset, messageBO);

        if (nextOffset == null) {
            return;
        }
        this.dispatchedOffset.set(nextOffset);
        this.blankSince = -1L;
    }

    private boolean isBlankExpired() {
        long now = System.currentTimeMillis();

        if (blankSince < 0) {
            blankSince = now;
            return false;
        }

        return now - blankSince >= BLANK_MAX_WAIT_MS;
    }

    private boolean isValid(MessageBO messageBO) {
        if (null == messageBO) {
            return false;
        }

        if (isOverflow(messageBO.getMessageLength())) {
            return false;
        }

        return messageBO.isValid();
    }

    private boolean hasNewEvent() {
        if (dispatchedOffset.get() < 0) {
            return false;
        }

        long maxOffset = commitLog.getMaxOffset();
        return this.dispatchedOffset.get() < maxOffset;
    }

    private boolean isOverflow(int size) {
        return this.dispatchedOffset.get() + size > commitLog.getMaxOffset();
    }
}
