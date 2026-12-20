package com.wolfmq.store.domain.commitlog.file.flush.flusher;

import com.wolfmq.common.domain.offset.QueueProgress;
import com.wolfmq.common.domain.offset.commitlog.OffsetCodec;
import com.wolfmq.common.foundation.mmap.MappedFileQueue;
import com.wolfmq.store.domain.commitlog.vo.GroupCommitRequest;
import cn.coderule.common.util.concurrent.ThreadUtil;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueStatus;
import com.wolfmq.store.domain.commitlog.file.FileCommitLog;
import com.wolfmq.common.foundation.lock.commitlog.CommitLogLock;
import com.wolfmq.common.foundation.lock.commitlog.CommitLogSpinLock;
import java.util.LinkedList;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class GroupFlusher extends Flusher {
    private static final long FLUSH_JOIN_TIME = 5 * 60 * 1000;

    /**
     * upper bound of the flush attempts for one request,
     * about one second with the 1ms wait
     */
    private static final int FLUSH_RETRY_TIMES = 1000;

    private final MappedFileQueue fileQueue;
    private final OffsetCodec offsetCodec;
    private final QueueProgress queueProgress;

    private volatile LinkedList<GroupCommitRequest> requestsWrite = new LinkedList<>();
    private volatile LinkedList<GroupCommitRequest> requestsRead = new LinkedList<>();

    private final CommitLogLock lock = new CommitLogSpinLock();

    public GroupFlusher(FileCommitLog commitLog, QueueProgress queueProgress) {
        this.fileQueue = commitLog.getMappedFileQueue();
        this.offsetCodec = commitLog.getOffsetCodec();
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
        fileQueue.flush(0);
        writeCheckpoint();
    }

    private void flush() {
        if (this.requestsRead.isEmpty()) {
            forceFlush();
            return;
        }

        for (GroupCommitRequest req : this.requestsRead) {
            boolean flushOK = flushFileQueue(req);
            wakeupRequest(req, flushOK);
        }

        writeCheckpoint();
        this.requestsRead = new LinkedList<>();
    }

    private void writeCheckpoint() {
        long flushOffset = offsetCodec.encode(
            fileQueue.getFlushPosition()
        );

        queueProgress.updateCommitOffset(flushOffset);
    }

    /**
     * @renamed from flush to flushFileQueue
     * @param request group commit request
     * @return flush status
     */
    private boolean flushFileQueue(GroupCommitRequest request) {
        boolean flushOK = fileQueue.getFlushPosition() >= request.getNextOffset();

        for (int i = 0; i < FLUSH_RETRY_TIMES && !flushOK; i++) {
            fileQueue.flush(0);
            flushOK = fileQueue.getFlushPosition() >= request.getNextOffset();

            if (flushOK) {
                break;
            }

            ThreadUtil.sleep(1);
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
