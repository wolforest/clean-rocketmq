package com.wolfmq.store.domain.consumequeue.file;

import cn.coderule.common.util.concurrent.ThreadUtil;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.config.store.ConsumeQueueConfig;
import com.wolfmq.common.domain.consumequeue.QueueType;
import com.wolfmq.common.domain.commitlog.dispatch.CommitEvent;
import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.domain.consumequeue.QueueUnit;
import com.wolfmq.common.foundation.mmap.SelectedMappedBuffer;
import com.wolfmq.common.domain.consumequeue.ConsumeQueue;
import com.wolfmq.common.foundation.mmap.MappedFile;
import com.wolfmq.common.foundation.mmap.MappedFileQueue;
import com.wolfmq.store.infra.file.DefaultMappedFileQueue;
import com.wolfmq.common.domain.offset.QueueProgress;
import java.io.File;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

/**
 * @renamed from DefaultConsumeQueue to FileConsumeQueue
 */
@Slf4j
public class FileConsumeQueue implements ConsumeQueue {
    @Getter
    private final String topic;
    @Getter
    private final int queueId;
    @Getter
    private MappedFileQueue mappedFileQueue;

    private final StoreConfig storeConfig;
    private final ConsumeQueueConfig queueConfig;
    private final QueueProgress queueProgress;
    private final ByteBuffer writeBuffer;

    public FileConsumeQueue(
        String topic,
        int queueId,
        StoreConfig storeConfig,
        QueueProgress queueProgress
    ) {
        this.topic = topic;
        this.queueId = queueId;
        this.storeConfig = storeConfig;
        this.queueConfig = storeConfig.getConsumeQueue();
        this.queueProgress = queueProgress;

        this.writeBuffer = ByteBuffer.allocate(this.queueConfig.getUnitSize());

        initMappedFileQueue();
    }

    @Override
    public QueueType getQueueType() {
        return QueueType.FILE;
    }

    @Override
    public int getUnitSize() {
        return queueConfig.getUnitSize();
    }

    @Override
    public void enqueue(CommitEvent event) {
        if (!preEnqueue(event)) return;

        for (int i = 0; i < queueConfig.getMaxEnqueueRetry(); i++) {
            boolean success = insert(event);
            if (success) {
                postEnqueue(event);
                return;
            }

            log.warn("[BUG]ConsumeQueue.enqueue failed, retry {} times", i);
            ThreadUtil.sleep(1000);
        }

        log.error("[BUG]consume queue can not write, {} {}", this.topic, this.queueId);
    }

    @Override
    public QueueUnit get(long offset) {
        if (offset < getMinOffset()) {
            return null;
        }

        long positon = offset * queueConfig.getUnitSize();
        SelectedMappedBuffer buffer = select(positon, queueConfig.getUnitSize());
        if (buffer == null) {
            return null;
        }

        QueueUnit unit = createQueueUnit(positon, buffer);
        buffer.release();
        return unit;
    }

    @Override
    public List<QueueUnit> get(long offset, int num) {
        if (offset < getMinOffset()) {
            return List.of();
        }

        long maxOffset = getMaxOffset();
        if (maxOffset > 0 && offset >= maxOffset) {
            return List.of();
        }

        long position = offset * queueConfig.getUnitSize();
        SelectedMappedBuffer buffer = select(position);
        if (buffer == null) {
            return List.of();
        }

        List<QueueUnit> result = new ArrayList<>(num);
        for (int i = 0; i < num; i++) {
            if (!buffer.getByteBuffer().hasRemaining()) {
                break;
            }

            QueueUnit unit = createQueueUnit(position, buffer);
            result.add(unit);
            position += queueConfig.getUnitSize();
        }

        buffer.release();
        return result;
    }

    /**
     * decode the unit at the buffer's current position and move the position past it.
     * the buffer must be confined to the written range, as returned by select(long).
     *
     * @return the unit read from the buffer, queueOffset is not carried by the unit
     *         and stays 0; null when fewer bytes than a whole unit remain (still being
     *         written or beyond the written range), the position is untouched when null
     */
    public QueueUnit select(ByteBuffer byteBuffer) {
        int unitSize = queueConfig.getUnitSize();
        if (byteBuffer.remaining() < unitSize) {
            return null;
        }

        int position = byteBuffer.position();
        ByteBuffer record = byteBuffer.slice();
        record.limit(unitSize);
        byteBuffer.position(position + unitSize);

        return decodeUnit(record);
    }

    @Override
    public long getMinOffset() {
        return mappedFileQueue.getMinOffset() / queueConfig.getUnitSize();
    }

    @Override
    public long rollToOffset(long offset) {
        int fileSize = queueConfig.getFileSize();
        int totalUnits = fileSize / queueConfig.getUnitSize();

        // nextFile's minOffset =
        // currentFile's minOffset(offset - offset % totalUnits)
        // + totalUnits
        return offset - offset % totalUnits + totalUnits ;
    }

    /**
     * the index behind the last written unit, derived from the mapped files:
     * the last file's start position plus its insert position, in unit index.
     * inflated between load() and recover() (loaded files are published full),
     * accurate once the recovery has calibrated the write position.
     */
    @Override
    public long getMaxOffset() {
        return mappedFileQueue.getMaxOffset() / queueConfig.getUnitSize();
    }

    /**
     * the index the next unit will take, read without advancing the counter:
     * the counter is advanced when the unit is written (postEnqueue)
     */
    @Override
    public long assignOffset() {
        return queueProgress.assignQueueOffset(topic, queueId);
    }

    /** the unit with this index is on disk: the counter moves to behind it */
    @Override
    public void advanceOffset(long offset) {
        queueProgress.advanceQueueOffset(topic, queueId, offset);
    }

    @Override
    public void load() {
        mappedFileQueue.load();
    }

    public void flush() {
        flush(0);
    }

    public void flush(int minPages) {
        this.mappedFileQueue.flush(minPages);
    }

    @Override
    public void destroy() {
        mappedFileQueue.destroy();
    }

    private QueueUnit createQueueUnit(long position, SelectedMappedBuffer buffer) {
        QueueUnit unit = decodeUnit(buffer.getByteBuffer());
        unit.setQueueOffset(position / queueConfig.getUnitSize());
        return unit;
    }

    private QueueUnit decodeUnit(ByteBuffer byteBuffer) {
        long commitOffset = byteBuffer.getLong();
        int messageSize = byteBuffer.getInt();
        long tagsCode = byteBuffer.getLong();

        return QueueUnit.builder()
            .commitOffset(commitOffset)
            .messageSize(messageSize)
            .tagsCode(tagsCode)
            .unitSize(queueConfig.getUnitSize())
            .build();
    }

    private void initMappedFileQueue() {
        String path = storeConfig.getPath().getConsumeQueuePath()
            + File.separator
            + topic
            + File.separator
            + queueId;
        this.mappedFileQueue = new DefaultMappedFileQueue(path, queueConfig.getFileSize());
    }

    private SelectedMappedBuffer select(long offset) {
        MappedFile mappedFile = mappedFileQueue.getMappedFileByOffset(offset);
        if (mappedFile == null) {
            return null;
        }

        int position = (int)(offset % queueConfig.getFileSize());
        return mappedFile.select(position);
    }

    private SelectedMappedBuffer select(long position, int size) {
        MappedFile mappedFile = mappedFileQueue.getMappedFileByOffset(position);
        if (mappedFile == null) {
            return null;
        }

        int filePosition = (int)(position % queueConfig.getFileSize());
        return mappedFile.select(filePosition, size);
    }

    private boolean insert(CommitEvent event) {
        MessageBO messageBO = event.getMessageBO();

        long offset = messageBO.getQueueOffset() * queueConfig.getUnitSize();
        if (!validateOffset(messageBO.getQueueOffset(), offset)) {
            log.warn("[BUG] consumequeue event rejected by validateOffset, topic: {}, queueId: {}, queueOffset: {}",
                topic, queueId, messageBO.getQueueOffset());
            return true;
        }

        MappedFile mappedFile = getAndInitMappedFile(messageBO.getQueueOffset(), offset);
        if (!holdMappedFile(mappedFile, messageBO)) {
            return false;
        }

        setWriteBuffer(event);
        insertMappedFile(mappedFile, this.writeBuffer, true);
        return true;
    }

    private void insertMappedFile(MappedFile mappedFile, ByteBuffer buffer) {
        insertMappedFile(mappedFile, buffer, false);
    }

    private void insertMappedFile(MappedFile mappedFile, ByteBuffer buffer, boolean releaseFile) {
        try {
            if (queueConfig.isEnableInsertByFileChannel()) {
                mappedFile.insertToChannel(buffer);
            } else {
                mappedFile.insert(buffer);
            }
        } finally {
            if (releaseFile) {
                mappedFile.release();
            }
        }
    }

    private boolean holdMappedFile(MappedFile mappedFile, MessageBO messageBO) {
        if (mappedFile == null) {
            return false;
        }

        if (!mappedFile.hold()) {
            log.warn("Failed to hold mappedFile, topic: {}, queueId: {}",
                messageBO.getTopic(), messageBO.getQueueId()
            );
            return false;
        }

        return true;
    }

    /**
     * validate queue offset
     *  - if mappedFileQueue is empty, return true
     *  - if mappedFileQueue is not empty, the offset should be
     *      - in the range of the last MappedFile
     *      - or in the next last MappedFile
     *
     * @param offset queueUnit index
     * @param position queue offset
     * @return true | false
     */
    private boolean validateOffset(long offset, long position) {
        if (0 == offset) {
            return true;
        }

        MappedFile last = mappedFileQueue.getLastMappedFile();
        if (last == null) {
            return true;
        }

        if (last.containsOffset(position)) {
            return !last.isFull();
        }

        if (position < last.getMinOffset()) {
            return false;
        }

        return position <= last.getMinOffset() + last.getFileSize() * 2L;
    }

    /**
     * get MappedFile by queue index and offset
     * if the MappedFile exists, return it
     * else create a new MappedFile and init it
     *
     * @param offset queueUnit index
     * @param position queue position
     * @return mappedFile
     */
    private MappedFile getAndInitMappedFile(long offset, long position) {
        MappedFile last = mappedFileQueue.getLastMappedFile();
        if (last != null && last.containsOffset(position)) {
            return last;
        }

        long fileOffset = position - position % queueConfig.getFileSize();
        boolean isQueueEmpty = mappedFileQueue.isEmpty();
        MappedFile file = mappedFileQueue.createMappedFileByStartOffset(fileOffset);
        if (file == null) {
            return null;
        }

        if (!isQueueEmpty) {
            return file;
        }

        initMappedFile(file, offset, position);
        return file;
    }

    private void initMappedFile(MappedFile mappedFile, long offset, long position) {
        if (0 == offset || 0 != mappedFile.getInsertPosition()) {
            return;
        }

        mappedFileQueue.setFlushPosition(position);
        mappedFileQueue.setCommitPosition(position);

        preFillBlank(mappedFile, position);
        log.info("pre fill blank to file: {}, offset: {}.", mappedFile.getFileName(), position);
    }

    private void preFillBlank(final MappedFile mappedFile, final long position) {
        ByteBuffer byteBuffer = ByteBuffer.allocate(queueConfig.getUnitSize());
        byteBuffer.putLong(0L);
        byteBuffer.putInt(Integer.MAX_VALUE);
        byteBuffer.putLong(0L);
        byteBuffer.flip();

        int until = (int) (position % mappedFile.getFileSize());
        for (int i = 0; i < until; i += queueConfig.getUnitSize()) {
            insertMappedFile(mappedFile, byteBuffer);
        }
    }

    private void setWriteBuffer(CommitEvent event) {
        MessageBO messageBO = event.getMessageBO();
        this.writeBuffer.flip();
        this.writeBuffer.limit(queueConfig.getUnitSize());

        this.writeBuffer.putLong(messageBO.getCommitOffset());
        this.writeBuffer.putInt(messageBO.getMessageLength());
        this.writeBuffer.putLong(messageBO.getTagsCode());

        this.writeBuffer.flip();
    }

    private boolean preEnqueue(CommitEvent event) {
        MessageBO messageBO = event.getMessageBO();
        // check commitOffset, skip if
        long commitOffset = messageBO.getCommitOffset();
        if (!queueProgress.reachesQueueCommitOffset(topic, queueId, commitOffset)) {
            return false;
        }

        // assign queue offset if needed
        if (messageBO.getQueueOffset() < 0) {
            messageBO.setQueueOffset(assignOffset());
            messageBO.setAssignedQueueOffset(true);
        }

        return true;
    }

    /** the unit is on disk: the counter moves to behind its index */
    private void postEnqueue(CommitEvent event) {
        MessageBO messageBO = event.getMessageBO();
        if (messageBO.isAssignedQueueOffset()) {
            advanceOffset(messageBO.getQueueOffset());
        }
    }
}
