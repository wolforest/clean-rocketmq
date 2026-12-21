package com.wolfmq.store.domain.consumequeue.file;

import cn.coderule.common.concurrent.thread.ServiceThread;
import cn.coderule.common.util.lang.string.StringUtil;
import com.wolfmq.common.config.store.ConsumeQueueConfig;
import com.wolfmq.common.domain.offset.QueueProgress;
import com.wolfmq.common.foundation.mmap.MappedFileQueue;
import com.wolfmq.store.domain.consumequeue.service.ConsumeQueueRegistry;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class ConsumeQueueFlusher extends ServiceThread implements ConsumeQueueRegistry {
    private final ConsumeQueueConfig config;
    private final QueueProgress queueProgress;

    private long lastFlushTime = 0;
    private final Set<FileConsumeQueue> queueSet = ConcurrentHashMap.newKeySet();

    public ConsumeQueueFlusher(ConsumeQueueConfig config, QueueProgress queueProgress) {
        this.config = config;
        this.queueProgress = queueProgress;
    }

    @Override
    public void register(FileConsumeQueue queue) {
        queueSet.add(queue);
    }

    @Override
    public String getServiceName() {
        return ConsumeQueueFlusher.class.getSimpleName();
    }

    @Override
    public void run() {
        log.info("{} service started", getServiceName());

        while (!this.isStopped()) {
            try {
                await(config.getFlushInterval());
                flush();
            } catch (Exception e) {
                log.warn("{} occurs exception.", getServiceName(), e);
            }
        }

        flush(config.getFlushRetryTimes(), 0);

        log.info("{} service end", getServiceName());
    }

    private void flush() {
        int minFlushPages = resolveMinFlushPages();
        flush(1, minFlushPages);
    }

    private void flush(int maxAttempts, int minFlushPages) {
        if (queueSet.isEmpty()) return;

        for (FileConsumeQueue queue : queueSet) {
            flushQueue(queue, minFlushPages, maxAttempts);
        }
    }

    private int resolveMinFlushPages() {
        int minFlushPages = config.getMinFlushPages();


        long now = System.currentTimeMillis();
        if (now - lastFlushTime >= config.getFlushAllInterval()) {
            lastFlushTime = now;
            minFlushPages = 0;
        }

        return minFlushPages;
    }

    private void flushQueue(FileConsumeQueue queue, int minFlushPages, int maxAttempts) {
        String topic = queue.getTopic();
        int queueId = queue.getQueueId();
        String snapshot = null;

        if (0 == minFlushPages) {
            snapshot = queueProgress.getQueueSnapshot(topic, queueId);
        }

        MappedFileQueue fileQueue = queue.getMappedFileQueue();
        flushFileQueue(fileQueue, minFlushPages, maxAttempts);

        if (0 == minFlushPages && StringUtil.notBlank(snapshot)) {
            queueProgress.saveQueueSnapshot(topic, queueId, snapshot);
        }
    }


    private void flushFileQueue(MappedFileQueue fileQueue, int minFlushPages, int maxAttempts) {
        for (int i = 0; i < maxAttempts; i++) {
            long before = fileQueue.getFlushPosition();
            if (before >= fileQueue.getMaxOffset()) {
                break;
            }

            fileQueue.flush(minFlushPages);

            if (fileQueue.getFlushPosition() <= before) {
                break;
            }
        }
    }
}
