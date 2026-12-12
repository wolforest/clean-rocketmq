package com.wolfmq.store.domain.commitlog.file.flush.manager;

import com.wolfmq.common.domain.messagequeue.dto.EnqueueStatus;
import com.wolfmq.common.domain.offset.QueueProgress;
import com.wolfmq.store.domain.commitlog.file.flush.FlushWatcher;
import com.wolfmq.store.domain.commitlog.file.flush.flusher.Flusher;
import com.wolfmq.store.domain.commitlog.file.flush.flusher.GroupFlusher;
import com.wolfmq.store.domain.commitlog.file.flush.flusher.IntervalCommitter;
import com.wolfmq.store.domain.commitlog.file.flush.flusher.IntervalFlusher;
import com.wolfmq.store.domain.commitlog.vo.GroupCommitRequest;
import com.wolfmq.common.domain.commitlog.flush.FlushType;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueResult;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueFuture;
import com.wolfmq.common.foundation.mmap.InsertResult;
import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.domain.offset.commitlog.OffsetCodec;
import com.wolfmq.store.domain.commitlog.file.FileCommitLog;
import java.util.concurrent.CompletableFuture;

/**
 * commitlog flush service
 *  - flush service: async/sync flusher
 *  - commit service: commit to cache
 *  - flush watcher: flush timeout watcher
 * functions:
 *  - flush
 *  - start/shutdown
 */
public class DefaultFlushManager implements FlushManager {
    private final FileCommitLog commitLog;
    private final QueueProgress queueProgress;

    private final Flusher committer;
    private final Flusher flusher;
    private final FlushWatcher flushWatcher;

    public DefaultFlushManager(FileCommitLog commitLog, QueueProgress queueProgress) {
        this.commitLog = commitLog;
        this.queueProgress = queueProgress;

        this.flushWatcher = new FlushWatcher();
        this.flusher = initFlusher();
        this.committer = new IntervalCommitter(commitLog.getCommitConfig(), commitLog.getMappedFileQueue(), flusher);
    }

    @Override
    public EnqueueFuture flush(InsertResult insertResult, MessageBO messageBO) {
        if (FlushType.SYNC.equals(commitLog.getCommitConfig().getFlushType())) {
            return syncFlush(insertResult, messageBO);
        }

        return asyncFlush(insertResult, messageBO);
    }

    @Override
    public void start() throws Exception {
        this.flusher.start();
        this.flushWatcher.start();

        if (commitLog.getCommitConfig().isEnableWriteCache()) {
            this.committer.start();
        }
    }

    @Override
    public void shutdown() throws Exception {
        this.flusher.shutdown();
        this.flushWatcher.shutdown();

        if (commitLog.getCommitConfig().isEnableWriteCache()) {
            this.committer.shutdown();
        }
    }

    private Flusher initFlusher() {
        if (FlushType.SYNC.equals(commitLog.getCommitConfig().getFlushType())) {
            return new GroupFlusher(commitLog, queueProgress);
        }

        return new IntervalFlusher(commitLog, queueProgress);
    }

    private EnqueueFuture syncFlush(InsertResult insertResult, MessageBO messageBO) {
        updateFlusherMaxOffset(messageBO);

        if (!messageBO.isWaitStore()) {
            flusher.wakeup();
            return EnqueueFuture.success(insertResult, messageBO);
        }

        GroupCommitRequest request = createGroupCommitRequest(insertResult);
        flusher.addRequest(request);
        flushWatcher.addRequest(request);

        return formatResult(insertResult, request, messageBO);
    }

    private EnqueueFuture asyncFlush(InsertResult insertResult, MessageBO messageBO) {
        updateFlusherMaxOffset(messageBO);

        if (commitLog.getCommitConfig().isEnableWriteCache()) {
            committer.wakeup();
        } else {
            flusher.wakeup();
        }

        return EnqueueFuture.success(insertResult, messageBO);
    }

    private EnqueueFuture formatResult(InsertResult insertResult, GroupCommitRequest request, MessageBO messageBO) {
        CompletableFuture<EnqueueResult> result = request.future()
            .thenApply(
                flushStatus -> buildEnqueueResult(flushStatus, insertResult, messageBO)
            );

        return EnqueueFuture.builder()
            .insertResult(insertResult)
            .future(result)
            .build();
    }

    private EnqueueResult buildEnqueueResult(EnqueueStatus status, InsertResult insertResult, MessageBO messageBO) {
        return EnqueueResult.builder()
            .status(status)
            .insertResult(insertResult)
            .storeGroup(messageBO.getStoreGroup())
            .messageId(messageBO.getUniqueKey())
            .transactionId(messageBO.getTransactionId())
            .commitOffset(messageBO.getCommitOffset())
            .queueId(messageBO.getQueueId())
            .queueOffset(messageBO.getQueueOffset())
            .build();
    }

    private void updateFlusherMaxOffset(MessageBO messageBO) {
        // messageBO.commitOffset is the encoded START of the record; the flush watermark
        // has to be the encoded END, so a completed flush covers the record wedged in
        OffsetCodec codec = new OffsetCodec(
            messageBO.getCommitShard(),
            commitLog.getCommitConfig().getMaxShardingNumber()
        );
        long endOffset = codec.decode(messageBO.getCommitOffset()) + messageBO.getMessageLength();
        flusher.setMaxOffset(codec.encode(endOffset));
    }

    private GroupCommitRequest createGroupCommitRequest(InsertResult insertResult) {
        long nextOffset = insertResult.getWroteOffset() + insertResult.getWroteBytes();
        long deadLine = System.nanoTime() + commitLog.getCommitConfig().getFlushTimeout() * 1_000_000L;

        return GroupCommitRequest.builder()
            .offset(insertResult.getWroteOffset())
            .nextOffset(nextOffset)
            .deadLine(deadLine)
            .build();
    }
}
