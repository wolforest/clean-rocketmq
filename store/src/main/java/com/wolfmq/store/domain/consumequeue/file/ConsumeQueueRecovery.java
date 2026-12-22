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

    /**
     * three entries for three states, the branch tells the recovery policy:
     *  1. clean shutdown: trust the checkpoint, restore to the exact offset
     *  2. abnormal exit with a checkpoint: scan from the recorded position
     *  3. abnormal exit without a checkpoint: scan the last three files
     */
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
     * trust the progress on a clean shutdown, the write position is put behind
     * the last written unit.
     * the counter holds the index of the last written unit (inclusive, the
     * write path advances it to the written index after the unit is on
     * disk), so the position behind it is (maxOffset + 1) * unitSize; it may
     * run ahead of the data, then the phantom units behind the data stay
     * readable as blanks
     *
     * @param maxOffset the index of the last written unit, what QueueProgress.getQueueOffset restores
     */
    private void recoverToOffset(FileConsumeQueue queue, long maxOffset) {
        MappedFileQueue fileQueue = queue.getMappedFileQueue();
        long maxPosition = (maxOffset + 1) * queue.getUnitSize();

        MappedFile lastFile = null;
        List<MappedFile> dirtyFiles = new ArrayList<>();

        for (MappedFile file : fileQueue.getMappedFiles()) {
            if (null != lastFile) {
                dirtyFiles.add(file);
                continue;
            }

            // the last written byte decides, so a queue ending exactly at the
            // end of its last file still finds the file
            if (file.containsOffset(maxPosition - 1)) {
                lastFile = file;
            }
        }

        if (null == lastFile) {
            log.error("[BUG]checkpoint offset is out of the mapped files,"
                    + " recover like no checkpoint, topic: {}, queueId: {}, maxOffset: {}",
                queue.getTopic(), queue.getQueueId(), maxOffset);
            recoverLastThreeFiles(queue);
            return;
        }

        setMaxPosition(fileQueue, lastFile, maxPosition);
        fileQueue.removeMappedFiles(dirtyFiles);
    }

    private void recoverLastThreeFiles(FileConsumeQueue queue) {
        MappedFileQueue mappedFileQueue = queue.getMappedFileQueue();
        MappedFile mappedFile;
        int size = mappedFileQueue.size();

        if (size <= 0) {
            return;
        } else if (size > 3) {
            mappedFile = mappedFileQueue.getMappedFileByIndex(size - 3);
        } else {
            mappedFile = mappedFileQueue.getMappedFileByIndex(0);
        }

        recoverFromOffset(queue, mappedFile.getMinOffset() / queue.getUnitSize());
    }

    /**
     * scan from the max offset on an abnormal exit, the data on disk is the source of truth
     *  - the scan starts at the file which holds the start offset, each file is
     *    scanned from its own start
     *  - the first invalid unit stops the scan: the data ends behind the last
     *    valid one, a file without any valid unit is garbage
     *  - a garbage file, and all the files behind it, are removed
     *  - the progress is put behind the last valid unit, the write position too
     *
     * @param startOffset queue offset to scan from, behind the last written unit
     */
    private void recoverFromOffset(FileConsumeQueue queue, long startOffset) {
        long startPosition = startOffset * config.getUnitSize();
        int startFileIndex = firstDataFileIndex(queue, startPosition);

        MappedFileQueue fileQueue = queue.getMappedFileQueue();
        List<MappedFile> files = fileQueue.getMappedFiles();

        long maxPosition = -1;
        MappedFile lastValidFile = null;
        List<MappedFile> dirtyFiles = new ArrayList<>();

        for (int i = startFileIndex; i < files.size(); i++) {
            MappedFile file = files.get(i);
            long fileValidPosition = scanValidUnits(queue, file);

            if (fileValidPosition == file.getMinOffset()) {
                // nothing valid in this file: it and everything behind it is garbage
                dirtyFiles.addAll(files.subList(i, files.size()));
                break;
            }

            lastValidFile = file;
            maxPosition = fileValidPosition;

            if (fileValidPosition < file.getMinOffset() + file.getFileSize()) {
                // the data ends inside this file: everything behind it is garbage
                dirtyFiles.addAll(files.subList(i + 1, files.size()));
                break;
            }
        }

        if (null != lastValidFile && maxPosition > 0) {
            long maxOffset = maxPosition / config.getUnitSize() - 1;
            queueProgress.updateQueueOffset(queue.getTopic(), queue.getQueueId(), maxOffset);

            setMaxPosition(fileQueue, lastValidFile, maxPosition);
        } else {
            // nothing valid anywhere: the queue starts over, no record (-1)
            log.error("[BUG]no valid unit in the scanned files, drop {} file(s) and restart"
                    + " the queue from zero, topic: {}, queueId: {}",
                    files.size(), queue.getTopic(), queue.getQueueId()
            );

            queueProgress.updateQueueOffset(queue.getTopic(), queue.getQueueId(), -1);
        }

        fileQueue.removeMappedFiles(dirtyFiles);
    }

    /** the file which holds the position; out of range it is the last three files */
    private int findStartFileIndex(List<MappedFile> files, long position) {
        for (int i = 0; i < files.size(); i++) {
            if (files.get(i).containsOffset(position)) {
                return i;
            }
        }
        return lastResortFileIndex(files.size());
    }

    private int lastResortFileIndex(int size) {
        return Math.max(0, size - 3);
    }

    /**
     * walk back from the file which holds the position over files without valid
     * units, return the index of the first file that holds data: the checkpoint
     * may point at a file without any, the data may sit in the file before it.
     * out of range the walk starts at the last three files; it stops at the
     * first file even when it holds none, an all-empty queue is the caller's case
     */
    private int firstDataFileIndex(FileConsumeQueue queue, long startPosition) {
        MappedFileQueue fileQueue = queue.getMappedFileQueue();
        List<MappedFile> files = fileQueue.getMappedFiles();

        int index = findStartFileIndex(files, startPosition);
        while (index > 0) {
            MappedFile file = files.get(index);
            long fileValidPosition = scanValidUnits(queue, file);
            if (fileValidPosition > file.getMinOffset()) {
                break;
            }
            index--;
        }
        return index;
    }

    /**
     * scan the file from its start and return the position behind the last valid
     * unit: minOffset when the file holds no valid unit at all, behind the last
     * one when the data ends inside the file, the end of the file when it is
     * written through.
     * a pre-filled blank is skipped, it guards the head of a file whose queue
     * started behind index zero; any other invalid unit stops the scan
     */
    private long scanValidUnits(FileConsumeQueue queue, MappedFile file) {
        SelectedMappedBuffer fileBuffer = file.select(0);
        if (null == fileBuffer) {
            return file.getMinOffset();
        }

        try {
            ByteBuffer byteBuffer = fileBuffer.getByteBuffer();
            int cursor = 0;
            long validPosition = file.getMinOffset();

            while (byteBuffer.remaining() >= config.getUnitSize()) {
                ByteBuffer record = byteBuffer.slice();
                record.limit(config.getUnitSize());

                long commitOffset = record.getLong();
                int messageSize = record.getInt();

                if (0 == commitOffset && Integer.MAX_VALUE == messageSize) {
                    // pre-filled blank: not data, the scan continues behind it
                    cursor += config.getUnitSize();
                    byteBuffer.position(cursor);
                    continue;
                }

                if (!isValidUnit(commitOffset, messageSize)) {
                    // blank tail, torn or corrupt unit: the data ends here
                    break;
                }

                queueProgress.updateQueueCommitOffset(queue.getTopic(), queue.getQueueId(), commitOffset);
                cursor += config.getUnitSize();
                validPosition = file.getMinOffset() + cursor;
                byteBuffer.position(cursor);
            }

            return validPosition;
        } finally {
            fileBuffer.release();
        }
    }

    private boolean isValidUnit(long commitOffset, int messageSize) {
        return commitOffset >= 0
            && messageSize > 0
            && messageSize != Integer.MAX_VALUE;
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

}
