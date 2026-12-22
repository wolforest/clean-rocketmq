package com.wolfmq.store.domain.consumequeue.file;

import com.wolfmq.common.config.store.ConsumeQueueConfig;
import com.wolfmq.common.domain.offset.QueueProgress;
import com.wolfmq.common.foundation.mmap.MappedFile;
import com.wolfmq.common.foundation.mmap.MappedFileQueue;
import com.wolfmq.common.foundation.mmap.SelectedMappedBuffer;
import com.wolfmq.store.domain.consumequeue.service.ConsumeQueueRegistry;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class ConsumeQueueRecovery implements ConsumeQueueRegistry {
    private final ConsumeQueueConfig config;
    private final QueueProgress queueProgress;

    private final Set<FileConsumeQueue> queueSet = new LinkedHashSet<>(128);

    public ConsumeQueueRecovery(ConsumeQueueConfig config, QueueProgress queueProgress) {
        this.config = config;
        this.queueProgress = queueProgress;
    }

    @Override
    public void register(FileConsumeQueue queue) {
        queueSet.add(queue);
    }

    public void recover() {
        if (queueSet.isEmpty()) return;

        // one broken queue must not stop the recovery of the others
        for (FileConsumeQueue queue : queueSet) {
            try {
                recoverQueue(queue);
            } catch (Exception e) {
                log.error("recover consume queue failed, topic: {}, queueId: {}",
                    queue.getTopic(), queue.getQueueId(), e);
            }
        }
    }

    private void recoverQueue(FileConsumeQueue queue) {
        if (queue.getMappedFileQueue().isEmpty()) {
            log.warn("consume queue has no mapped file, topic: {}, queueId: {}",
                queue.getTopic(), queue.getQueueId());
            return;
        }

        long maxOffset = queueProgress.getQueueOffset(queue.getTopic(), queue.getQueueId());
        if (maxOffset >= 0 && queueProgress.isShutdownSuccessfully()) {
            recoverToOffset(queue, maxOffset);
            return;
        }

        if (maxOffset >= 0) {
            recoverFromOffset(queue, maxOffset);
            return;
        }

        recoverLastThreeFiles(queue);
    }

    /**
     * trust the progress on a clean shutdown, the write position is put at the max offset
     *
     * @param maxOffset queue offset behind the last written unit, what QueueProgress.getQueueOffset returns
     */
    private void recoverToOffset(FileConsumeQueue queue, long maxOffset) {
        MappedFileQueue fileQueue = queue.getMappedFileQueue();
        long maxPosition = maxOffset * queue.getUnitSize();


        boolean findMaxPosition = false;
        MappedFile lastFile = null;
        List<MappedFile> dirtyFiles = new ArrayList<>();

        for (MappedFile file : fileQueue.getMappedFiles()) {
            if (findMaxPosition) {
                dirtyFiles.add(file);
                continue;
            }

            if (file.containsOffset(maxPosition - 1)) {
                lastFile = file;
                findMaxPosition = true;
            }
        }

        if (null == lastFile) {
            String msg = "[BUG]ConsumeQueue RecoverOffset Not Found:"
                    + "recoverOffset = " + maxOffset
                    + "topic = " +  queue.getTopic()
                    + "queueId = " + queue.getQueueId();
            throw new IllegalStateException(msg);
        }

        setMaxPosition(fileQueue, lastFile, maxPosition);
        fileQueue.removeMappedFiles(dirtyFiles);
    }

    /**
     * scan from the max offset on an abnormal exit, the data on disk is the source of truth
     *  - the file which holds the max offset is truncated at it if nothing is valid behind
     *  - a file without valid unit, and all the files behind it, are removed
     *  - the progress is put behind the last valid unit
     *
     * @param startOffset queue offset to scan from, behind the last written unit
     */
    private void recoverFromOffset(FileConsumeQueue queue, long startOffset) {
        MappedFileQueue fileQueue = queue.getMappedFileQueue();
        long startPosition = startOffset * config.getUnitSize();

        long maxPosition = -1;
        boolean findMaxPosition = false;
        MappedFile lastValidFile = null;
        List<MappedFile> dirtyFiles = new ArrayList<>();

        for (MappedFile file : fileQueue.getMappedFiles()) {
            long fileMinPosition = file.getMinOffset() ;
            long fileMaxPosition = fileMinPosition + file.getFileSize();

            // skip the file before startPosition
            if (startOffset <= fileMinPosition || startPosition >= fileMaxPosition) {
                continue;
            }

            // remove all files after max offset
            if (findMaxPosition) {
                dirtyFiles.add(file);
                continue;
            }

            // scan the MappedFile from startOffset or the start of the file
            Long maxPositionInfile = findLastQueueUnit(queue, file, startPosition);
            if (null != maxPositionInfile) {
                maxPosition = maxPositionInfile;
                lastValidFile = file;
                continue;
            }

            findMaxPosition = true;
        }

        if (null != lastValidFile && maxPosition > 0) {
            long maxOffset = maxPosition / config.getUnitSize();
            queueProgress.updateQueueOffset(queue.getTopic(), queue.getQueueId(), maxOffset);
            setMaxPosition(fileQueue, lastValidFile, maxPosition);
        }

        fileQueue.removeMappedFiles(dirtyFiles);
    }

    private void recoverLastThreeFiles(FileConsumeQueue queue) {
        MappedFileQueue mappedFileQueue = queue.getMappedFileQueue();
        MappedFile mappedFile;
        int size = mappedFileQueue.size();

        if (size > 3) {
            mappedFile = mappedFileQueue.getMappedFileByIndex(size - 3);
        } else if (size > 0) {
            mappedFile = mappedFileQueue.getMappedFileByIndex(0);
        } else {
            return;
        }

        recoverFromOffset(queue, mappedFile.getMinOffset() / queue.getUnitSize());
    }

    /**
     * publish the max position of the queue in bytes
     *  - the write position of the file which holds it:
     *      fileSize when the file is full, 0 when it's empty
     *  - the flush and commit position of the file queue
     */
    private void setMaxPosition(MappedFileQueue fileQueue, MappedFile mappedFile, long maxPosition) {
        long filePosition = maxPosition - mappedFile.getMinOffset();
        mappedFile.setInsertPosition((int) filePosition);

        fileQueue.setFlushPosition(maxPosition);
        fileQueue.setCommitPosition(maxPosition);
    }

    private Long findLastQueueUnit(FileConsumeQueue queue, MappedFile file, long fromPosition) {
        int startPosition = (int) (fromPosition % file.getFileSize());
        SelectedMappedBuffer fileBuffer = file.select(startPosition);
        if (fileBuffer == null) {
            return null;
        }

        try {
            ByteBuffer byteBuffer = fileBuffer.getByteBuffer();

            while (byteBuffer.remaining() > config.getUnitSize()) {
                ByteBuffer record = byteBuffer.slice();
                record.limit(config.getUnitSize());

                long commitOffset = record.getLong();
                int messageSize = record.getInt();

                // empty queue unit
                if (0 == commitOffset && 0 == messageSize) {
                    return (long) startPosition;
                }

                queueProgress.updateQueueCommitOffset(queue.getTopic(), queue.getQueueId(), commitOffset);
                startPosition += config.getUnitSize();
                byteBuffer.position(startPosition);
            }
        } finally {
            fileBuffer.release();
        }

        return null;
    }

}
