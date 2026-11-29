package com.wolfmq.common.domain.commitlog;

import cn.coderule.common.convention.service.Lifecycle;
import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueFuture;
import com.wolfmq.common.foundation.mmap.InsertResult;
import com.wolfmq.common.foundation.mmap.SelectedMappedBuffer;

public interface CommitLog extends Lifecycle {
    EnqueueFuture insert(MessageBO messageBO);

    MessageBO select(long offset, int size);

    MessageBO select(long offset);

    /**
     * get min offset, which is the start offset of the first mappedFile
     * @return minOffset
     */
    long getMinOffset();

    /**
     * get max offset, which is
     *  - the write position in default setting
     *  - or the commit position if enable write cache
     * @return maxOffset
     */
    long getMaxOffset();

    /**
     * assign commit offset
     *  - get current MappedFile
     *  - minOffset + writePosition
     * @param messageBO message
     *  - messageLength can't be null
     */
    void assignCommitOffset(MessageBO messageBO);

    /**
     * get flushed position
     * @return flushedPosition of the mappedFileQueue
     */
    long getFlushedPosition();

    /**
     * get unFlushed size
     * @return unFlushedSize of the mappedFileQueue
     */
    long getUnFlushedSize();

    /**
     * Raw data insertion for M/S mode
     *
     * @param offset commitLog offset
     * @param data data
     * @param dataStart data start position
     * @param insertSize data size
     * @return insert result
     */
    InsertResult insert(long offset, byte[] data, int dataStart, int insertSize);

    /**
     * Raw data selection for M/S mode
     *
     * @param offset commitLog offset
     * @return selected mapped buffer
     */
    SelectedMappedBuffer selectBuffer(long offset);

    /**
     * Raw data selection for M/S mode
     *
     * @param offset commitLog offset
     * @param size selected size
     * @return selected mapped buffer
     */
    SelectedMappedBuffer selectBuffer(long offset, int size);

    void destroy();
}
