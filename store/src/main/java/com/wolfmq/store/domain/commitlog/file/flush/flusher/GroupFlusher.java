package com.wolfmq.store.domain.commitlog.file.flush.flusher;

import com.wolfmq.common.domain.offset.QueueProgress;
import com.wolfmq.common.domain.offset.commitlog.OffsetCodec;
import com.wolfmq.common.foundation.mmap.MappedFileQueue;
import com.wolfmq.store.domain.commitlog.vo.GroupCommitRequest;
import cn.coderule.common.util.lang.ThreadUtil;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueStatus;
import com.wolfmq.store.domain.commitlog.file.FileCommitLog;
import com.wolfmq.common.foundation.lock.commitlog.CommitLogLock;
import com.wolfmq.common.foundation.lock.commitlog.CommitLogSpinLock;
import java.util.LinkedList;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class GroupFlusher extends Flusher {
    private static final long FLUSH_JOIN_TIME = 5 * 60 * 1000;

    private final FileCommitLog commitLog;
    private final QueueProgress queueProgress;

    private volatile LinkedList<GroupCommitRequest> requestsWrite = new LinkedList<>();
    private volatile LinkedList<GroupCommitRequest> requestsRead = new LinkedList<>();

    private final CommitLogLock lock = new CommitLogSpinLock();

    public GroupFlusher(FileCommitLog commitLog, QueueProgress queueProgress) {
        this.commitLog = commitLog;
        this.queueProgress = queueProgress;
    }

    @Override
    public String getServiceName() {
        return GroupFlusher.class.getSimpleName();
    }

    @Override
    public long getJoinTime() {
        return FLUSH_JOIN_TIME;
    }

    @Override
    public void addRequest(GroupCommitRequest request) {
        lock.lock();
        try {
            this.requestsWrite.add(request);
        } finally {
            lock.unlock();
        }
        this.wakeup();
    }

    @Override
    public void run() {
        while (!this.isStopped()) {
            try {
                await(10);
                swapRequests();
                flush();
            } catch (Exception e) {
                log.warn("{} service has exception. ", this.getServiceName(), e);
            }
        }

        ThreadUtil.sleep(10, "GroupCommitService Exception, ");

        swapRequests();
        flush();
    }

    private void swapRequests() {
        lock.lock();
        try {
            LinkedList<GroupCommitRequest> tmp = this.requestsWrite;
            this.requestsWrite = this.requestsRead;
            this.requestsRead = tmp;
        } finally {
            lock.unlock();
        }
    }

    private void forceFlush() {
        // Because of individual messages is set to not sync flush, it
        // will come to this process
        commitLog.getMappedFileQueue().flush(0);
        queueProgress.updateCommitOffset(commitLog.getOffsetCodec().encode(maxOffset));
    }

    private void flush() {
        if (this.requestsRead.isEmpty()) {
            forceFlush();
            return;
        }

        long tmpOffset = this.maxOffset;
        for (GroupCommitRequest req : this.requestsRead) {
            boolean flushOK = flushFileQueue(req);
            wakeupRequest(req, flushOK);

            if (flushOK && req.getNextOffset() > tmpOffset) {
                tmpOffset = req.getNextOffset();
            }
        }

        // write check point
        queueProgress.updateCommitOffset(commitLog.getOffsetCodec().encode(tmpOffset));
        this.requestsRead = new LinkedList<>();
    }

    /**
     * @renamed from flush to flushFileQueue
     * @param request group commit request
     * @return flush status
     */
    private boolean flushFileQueue(GroupCommitRequest request) {
        MappedFileQueue fileQueue = commitLog.getMappedFileQueue();
        boolean flushOK = fileQueue.getFlushPosition() >= request.getNextOffset();

        // There may be a message in the next file, so a maximum of
        // two times the flush
        for (int i = 0; i < 2 && !flushOK; i++) {
            fileQueue.flush(0);
            flushOK = fileQueue.getFlushPosition() >= request.getNextOffset();
        }

        return flushOK;
    }

    private void wakeupRequest(GroupCommitRequest request, boolean flushOK) {
        EnqueueStatus status = flushOK
            ? EnqueueStatus.PUT_OK :
            EnqueueStatus.FLUSH_DISK_TIMEOUT;

        request.wakeup(status);
    }

}
