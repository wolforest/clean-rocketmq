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

        Long checkpointOffset = queueProgress.getCommitOffset(commitLog.getShardId());
        // encoded offsets are positive once data exists: a missing checkpoint and
        // a checkpoint of 0 both fall back to scanning the last files
        long maxOffset = null == checkpointOffset ? 0 : offsetCodec.decode(checkpointOffset);

        if (maxOffset > 0 && queueProgress.isShutdownSuccessfully()) {
            recoverToOffset(maxOffset);
            return;
        }

        if (maxOffset > 0) {
            recoverFromOffset(maxOffset);
            return;
        }

        recoverLastThreeFiles();
    }

    private void recoverToOffset(long maxOffset) {
        MappedFile mappedFile = fileQueue.getMappedFileByOffset(maxOffset);
        if (mappedFile == null) {
            log.error("[bug] can't find MappedFile for offset: {}", maxOffset);
            return;
        }

        writePosition(mappedFile, maxOffset);
    }

    private void writePosition(MappedFile mappedFile, long maxOffset) {
        int position = (int) (maxOffset - mappedFile.getMinOffset());
        mappedFile.setInsertPosition(position);

        fileQueue.setFlushPosition(maxOffset);
        fileQueue.setCommitPosition(maxOffset);
    }

    private void recoverFromOffset(long startOffset) {
        List<MappedFile> mappedFiles = fileQueue.getMappedFiles();

        long maxOffset = -1;
        boolean findMaxOffset = false;
        MappedFile lastValidFile = null;
        List<MappedFile> dirtyFiles = new ArrayList<>();

        /*
         * find max offset and remove all files after max offset.
         *  the last valid mappedFile maybe
         *  - the last in queue
         *  - not the last, then all files after it are dirty files
         */
        for (MappedFile file : mappedFiles) {
            // skip the file before startOffset
            if (startOffset < file.getMinOffset() || startOffset > file.getMaxOffset()) {
                continue;
            }

            // remove all files after max offset
            if (findMaxOffset) {
                dirtyFiles.add(file);
                continue;
            }

            // scan the MappedFile from startOffset or the start of the file
            Long maxOffsetInFile = findMaxOffsetInFile(file, startOffset);
            if (null != maxOffsetInFile) {
                maxOffset = maxOffsetInFile;
                lastValidFile = file;
                continue;
            }

            // remove the invalid mappedFile next to the last valid mappedFile
            findMaxOffset = true;
        }

        if (null != lastValidFile && maxOffset > 0) {
            writePosition(lastValidFile, maxOffset);
        }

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
        Long processOffset = startOffset;

        while (processOffset < mappedFile.getMaxOffset()) {
            messageBO = commitLog.select(processOffset);
            //dirty file, this should never happen
            if (null == messageBO) {
                log.error("invalid commitLog offset: {}", processOffset);
                break;
            }

            if (messageBO.isEndOfFile()) {
                return null;
            }

            if (!messageBO.isValid()) {
                break;
            }

            if (messageBO.getMessageLength() <= 0) {
                log.error("[BUG] invalid commitLog message length: {}, offset: {}",
                    messageBO.getMessageLength(), processOffset);
                break;
            }

            processOffset += messageBO.getMessageLength();
        }

        return processOffset;
    }

}
