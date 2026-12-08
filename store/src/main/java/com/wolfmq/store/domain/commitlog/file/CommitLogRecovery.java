package com.wolfmq.store.domain.commitlog.file;

import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.foundation.mmap.MappedFile;
import com.wolfmq.common.foundation.mmap.MappedFileQueue;
import com.wolfmq.common.domain.offset.QueueProgress;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class CommitLogRecovery {
    private final FileCommitLog commitLog;
    private final QueueProgress queueProgress;

    public CommitLogRecovery(FileCommitLog commitLog, QueueProgress queueProgress) {
        this.commitLog = commitLog;
        this.queueProgress = queueProgress;
    }

    public void recover() {
        if (commitLog.getMappedFileQueue().isEmpty()) {
            log.error("[bug] commit log is empty");
            return;
        }

        recoverMaxOffset();
    }

    private void recoverMaxOffset() {
        Long maxOffset = queueProgress.getCommitOffset(commitLog.getShardId());
        if (maxOffset != null) {
            maxOffset = commitLog.getOffsetCodec().decode(maxOffset);
        }

        if (null != maxOffset && queueProgress.isShutdownSuccessfully()) {
            recoverToMaxOffset(maxOffset);
            return;
        }

        if (null != maxOffset) {
            recoverFromOffset(maxOffset);
            return;
        }

        recoverLastThreeFiles();
    }

    private void recoverToMaxOffset(long maxOffset) {
        MappedFile mappedFile = commitLog.getMappedFileQueue().getMappedFileByOffset(maxOffset);
        if (mappedFile == null) {
            log.error("[bug] can't find MappedFile for offset: {}", maxOffset);
            return;
        }

        /*
         * the checkpoint may be stale: valid records may extend beyond it after an
         * abnormal shutdown misjudged as a clean one. adopt the scanned frontier to
         * avoid rolling the write position back and overwriting existing records,
         * which leaves permanent holes in the commitlog.
         */
        Long frontier = findMaxOffsetInFile(mappedFile, maxOffset);
        if (null != frontier && frontier > maxOffset) {
            log.warn("commitLog has valid records beyond the checkpoint offset, adopt the scanned frontier: checkpointOffset={}, frontier={}",
                maxOffset, frontier);
            maxOffset = frontier;
        }

        mappedFile.setInsertOffset(maxOffset);
    }

    private void recoverFromOffset(long startOffset) {
        MappedFileQueue mappedFileQueue = commitLog.getMappedFileQueue();
        List<MappedFile> mappedFiles = mappedFileQueue.getMappedFiles();

        Long maxOffset = null;
        boolean findMaxOffset = false;
        MappedFile lastValidFile = null;
        List<MappedFile> dirtyFiles = new ArrayList<>();

        /*
         * find max offset and remove all files after max offset.
         *  the last valid mappedFile maybe
         *  - the last in queue
         *  - not the last, then all files after it are dirty files
         */
        for (MappedFile mappedFile : mappedFiles) {
            // skip the file before startOffset
            if (mappedFile.getMaxOffset() < startOffset) {
                continue;
            }

            // remove all files after max offset
            if (findMaxOffset) {
                dirtyFiles.add(mappedFile);
                continue;
            }

            // scan the MappedFile from startOffset or the start of the file
            Long maxOffsetInFile = findMaxOffsetInFile(mappedFile, startOffset);
            if (null != maxOffsetInFile) {
                maxOffset = maxOffsetInFile;
                lastValidFile = mappedFile;
                continue;
            }

            // remove the invalid mappedFile next to the last valid mappedFile
            findMaxOffset = true;
            dirtyFiles.add(mappedFile);
        }

        if (null != lastValidFile && null != maxOffset) {
            lastValidFile.setInsertOffset(maxOffset);
        }
        mappedFileQueue.removeMappedFiles(dirtyFiles);
    }

    private void recoverLastThreeFiles() {
        MappedFileQueue mappedFileQueue = commitLog.getMappedFileQueue();
        MappedFile mappedFile;
        int size = mappedFileQueue.size();

        if (size > 3) {
            mappedFile = mappedFileQueue.getMappedFileByIndex(size - 3);
        } else if (size > 0) {
            mappedFile = mappedFileQueue.getMappedFileByIndex(0);
        } else {
            return;
        }

        recoverFromOffset(mappedFile.getMinOffset());
    }

    private Long findMaxOffsetInFile(MappedFile mappedFile, Long startOffset) {
        MessageBO messageBO;
        Long processOffset = mappedFile.containsOffset(startOffset)
            ? startOffset
            : mappedFile.getMinOffset();

        while (processOffset < mappedFile.getMaxOffset()) {
            messageBO = commitLog.select(processOffset);
            //dirty file, this should never happen
            if (null == messageBO) {
                processOffset = null;
                log.error("invalid commitLog offset: {}", processOffset);
                break;
            }

            if (!messageBO.isValid()) {
                break;
            }

            processOffset += messageBO.getMessageLength();
        }

        return processOffset;
    }

}
