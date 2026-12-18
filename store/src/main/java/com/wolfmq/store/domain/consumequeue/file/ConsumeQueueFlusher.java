package com.wolfmq.store.domain.consumequeue.file;

import cn.coderule.common.lang.concurrent.thread.ServiceThread;
import com.wolfmq.common.config.store.ConsumeQueueConfig;
import com.wolfmq.common.domain.offset.QueueProgress;
import com.wolfmq.common.foundation.mmap.MappedFileQueue;
import com.wolfmq.store.domain.consumequeue.service.ConsumeQueueRegistry;
import java.util.LinkedHashSet;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class ConsumeQueueFlusher extends ServiceThread implements ConsumeQueueRegistry {
    private final ConsumeQueueConfig config;
    private final QueueProgress queueProgress;

    private long lastFlushTime = 0;
    private final Set<FileConsumeQueue> queueSet = new LinkedHashSet<>(128);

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
        int minFlushPages = getMinFlushPages();
        flush(1, minFlushPages);
    }

    private void flush(int retryTimes, int minFlushPages) {
        if (queueSet.isEmpty()) return;

        for (FileConsumeQueue queue : queueSet) {
            flushQueue(queue, minFlushPages, retryTimes);
        }
    }

    private int getMinFlushPages() {
        int minFlushPages = config.getMinFlushPages();


        long now = System.currentTimeMillis();
        if (now - lastFlushTime >= config.getFlushAllInterval()) {
            lastFlushTime = now;
            minFlushPages = 0;
        }

        return minFlushPages;
    }

    private void flushQueue(FileConsumeQueue queue, int minFlushPages, int retryTimes) {
        String topic = queue.getTopic();
        int queueId = queue.getQueueId();

        String snapshot = queueProgress.getQueueSnapshot(topic, queueId);

        MappedFileQueue fileQueue = queue.getMappedFileQueue();
        for (int i = 0; i < retryTimes; i++) {
            fileQueue.flush(minFlushPages);
        }

        if (0 == minFlushPages) {
            queueProgress.saveQueueSnapshot(topic, queueId, snapshot);
        }
    }


}
