package com.wolfmq.store.domain.commitlog.file;

import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.domain.offset.commitlog.OffsetCodec;
import com.wolfmq.common.foundation.mmap.MappedFile;
import com.wolfmq.common.foundation.mmap.MappedFileQueue;
import com.wolfmq.common.domain.offset.QueueProgress;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class CommitLogRecovery {
    private final FileCommitLog commitLog;
    private final MappedFileQueue fileQueue;
    private final OffsetCodec offsetCodec;
    private final QueueProgress queueProgress;

    public CommitLogRecovery(FileCommitLog commitLog, QueueProgress queueProgress) {
        this.commitLog = commitLog;
        this.fileQueue = commitLog.getMappedFileQueue();
        this.offsetCodec = commitLog.getOffsetCodec();
        this.queueProgress = queueProgress;
    }

    public void recover() {
        if (fileQueue.isEmpty()) {
            log.error("commit log is empty");
            return;
        }

        recoverMaxOffset();
    }

    private void recoverMaxOffset() {
        Long maxOffset = queueProgress.getCommitOffset(commitLog.getShardId());
        if (maxOffset != null) {
            maxOffset = offsetCodec.decode(maxOffset);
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

    private void recoverToMaxOffset(long maxPosition) {
        MappedFile mappedFile = fileQueue.getMappedFileByOffset(maxPosition);
        if (mappedFile == null) {
            log.error("[bug] can't find MappedFile for offset: {}", maxPosition);
            return;
        }


        int position = (int) (maxPosition - mappedFile.getMinOffset());
        mappedFile.setInsertPosition(position);

        fileQueue.setFlushPosition(maxPosition);
        fileQueue.setCommitPosition(maxPosition);
    }

    private void recoverFromOffset(long startOffset) {
        List<MappedFile> mappedFiles = fileQueue.getMappedFiles();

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


        long flushedOffset = null == maxOffset ? 0L : maxOffset;
        fileQueue.setFlushPosition(flushedOffset);
        fileQueue.setCommitPosition(flushedOffset);

        fileQueue.removeMappedFiles(dirtyFiles);
    }

    private void recoverLastThreeFiles() {
        MappedFile mappedFile;
        int size = fileQueue.size();

        if (size > 3) {
            mappedFile = fileQueue.getMappedFileByIndex(size - 3);
        } else if (size > 0) {
            mappedFile = fileQueue.getMappedFileByIndex(0);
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
