package com.wolfmq.store.domain.commitlog;

import com.wolfmq.common.domain.message.utils.MessageInstance;
import com.wolfmq.common.foundation.exception.EnqueueException;
import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.domain.commitlog.CommitLog;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueFuture;
import com.wolfmq.common.foundation.mmap.InsertResult;
import com.wolfmq.common.foundation.mmap.SelectedMappedBuffer;
import com.wolfmq.store.domain.offset.commitlog.OffsetCodec;
import com.wolfmq.store.domain.commitlog.file.CommitLogManager;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

/**
 * @renamed from CommitLogFacade to CommitLogManager
 * @renamed from CommitLogManager to CommitLogProxy
 * @renamed from CommitLogProxy to CommitLogFacade
 */
@Getter
@Slf4j
public class CommitLogFacade {
    private final CommitLogManager manager;
    private final OffsetCodec offsetCodec;

    public CommitLogFacade(CommitLogManager manager) {
        this.manager = manager;
        this.offsetCodec = manager.getOffsetCodec();
    }

    public EnqueueFuture insert(MessageBO messageBO) {
        try {
            return manager.selectByMessage(messageBO)
                .insert(messageBO);
        } catch (EnqueueException e) {
            log.error("[CommitLogManager]insert message failed: {}",  e.getMessage());
            return EnqueueFuture.failure(e.getStatus());
        }
    }

    /**
     * insert byte data to commitlog.
     * slave use this method to append data received from its master.
     *
     * @param offset commitOffset, where the data belongs: it must follow right behind
     *               what the shard already holds, see FileCommitLog#insert(long, byte[], int, int)
     * @param data data
     * @param dataStart dataStart
     * @param insertSize insertSize
     * @return insertResult
     */
    public InsertResult insert(long offset, byte[] data, int dataStart, int insertSize) {
        CommitLog commitLog = manager.selectByOffset(offset);

        long position = offsetCodec.decode(offset);
        return commitLog.insert(position, data, dataStart, insertSize);
    }

    public MessageBO select(long offset, int size) {
        try {
            CommitLog commitLog = manager.selectByOffset(offset);

            long position = offsetCodec.decode(offset);
            return commitLog.select(position, size);
        } catch (Exception e) {
            // a corrupted commitOffset routes to a nonexistent shard etc.
            // degrade to not-found instead of killing the whole dequeue batch
            log.error("[CommitLogFacade]select message failed: offset={}, size={}, error={}", offset, size, e.getMessage());
            return MessageInstance.notFound();
        }
    }

    public MessageBO select(long offset) {
        try {
            CommitLog commitLog = manager.selectByOffset(offset);

            long position = offsetCodec.decode(offset);
            return commitLog.select(position);
        } catch (Exception e) {
            log.error("[CommitLogFacade]select message failed: offset={}, error={}", offset, e.getMessage());
            return MessageInstance.notFound();
        }
    }

    public SelectedMappedBuffer selectBuffer(long offset) {
        CommitLog commitLog = manager.selectByOffset(offset);

        long position = offsetCodec.decode(offset);
        return commitLog.selectBuffer(position);
    }

    public SelectedMappedBuffer selectBuffer(long offset, int size) {
        CommitLog commitLog = manager.selectByOffset(offset);

        long position = offsetCodec.decode(offset);
        return commitLog.selectBuffer(position, size);
    }

    public boolean existsOffset(long offset) {
        try {
            SelectedMappedBuffer buffer = selectBuffer(offset);
            return buffer != null;
        } catch (Exception e) {
            log.error("CommitLog does not exists: {}",  e.getMessage());
            return false;
        }
    }

    public long getMinOffset(int shardId) {
        long offset = manager.selectByShard(shardId)
            .getMinOffset();

        return offsetCodec.encode(offset, shardId);
    }

    public long getMaxOffset(int shardId) {
        long offset = manager.selectByShard(shardId)
            .getMaxOffset();

        return offsetCodec.encode(offset, shardId);
    }

    public long getFlushedOffset(int shardId) {
        return manager.selectByShard(shardId).getFlushedPosition();
    }

    public long getUnFlushedSize(int shardId) {
        return manager.selectByShard(shardId).getUnFlushedSize();
    }

}
