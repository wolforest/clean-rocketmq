package com.wolfmq.store.domain.dispatcher.it;


import com.wolfmq.common.config.store.CommitConfig;
import com.wolfmq.common.domain.commitlog.CommitLog;
import com.wolfmq.common.domain.commitlog.dispatch.CommitEvent;
import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.domain.message.codec.MessageEncoder;
import com.wolfmq.common.testing.MessageMock;
import com.wolfmq.store.domain.commitlog.file.FileCommitLog;
import com.wolfmq.store.domain.dispatcher.dispatch.CommitListener;
import com.wolfmq.store.domain.dispatcher.dispatch.DispatchManager;
import com.wolfmq.common.domain.offset.QueueProgress;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class CommitListenerIntegrationTest extends BaseCommitListenerIntegrationTest {

    @Test
    void testCommitListenerDispatchedOffsetInitialization() {
        CommitListener dispatcher = createCommitDispatcher();

        assertEquals(0, dispatcher.getDispatchedOffset());
    }

    @Test
    void testCommitListenerSetDispatchedOffset() {
        CommitListener dispatcher = createCommitDispatcher();

        dispatcher.setDispatchedOffset(500L);

        assertEquals(500L, dispatcher.getDispatchedOffset());
    }

    @Test
    void testCommitListenerIncreaseDispatchedOffset() {
        CommitListener dispatcher = createCommitDispatcher();

        dispatcher.setDispatchedOffset(0);
        long result = dispatcher.increaseDispatchedOffset(128);

        assertEquals(128, result);
        assertEquals(128, dispatcher.getDispatchedOffset());
    }

    @Test
    void testCommitListenerIncreaseOffsetMultipleTimes() {
        CommitListener dispatcher = createCommitDispatcher();

        dispatcher.setDispatchedOffset(0);
        dispatcher.increaseDispatchedOffset(100);
        dispatcher.increaseDispatchedOffset(200);
        long result = dispatcher.increaseDispatchedOffset(50);

        assertEquals(350, result);
        assertEquals(350, dispatcher.getDispatchedOffset());
    }

    @Test
    void testCommitListenerServiceName() {
        CommitListener dispatcher = createCommitDispatcher();

        assertEquals("CommitListener-0", dispatcher.getServiceName());
    }

    @Test
    void testCommitHandlerManagerBroadcast() {
        AtomicInteger counter1 = new AtomicInteger(0);
        AtomicInteger counter2 = new AtomicInteger(0);

        handlerManager.register(event -> counter1.incrementAndGet());
        handlerManager.register(event -> counter2.incrementAndGet());

        MessageBO message = MessageMock.createMessage();
        CommitEvent event = CommitEvent.of(message);

        handlerManager.handle(event);

        assertEquals(1, counter1.get());
        assertEquals(1, counter2.get());
    }

    @Test
    void testCommitHandlerManagerMultipleEvents() {
        AtomicInteger counter = new AtomicInteger(0);
        handlerManager.register(event -> counter.incrementAndGet());

        for (int i = 0; i < 5; i++) {
            handlerManager.handle(CommitEvent.of(MessageMock.createMessage()));
        }

        assertEquals(5, counter.get());
    }

    @Test
    void testDispatchManagerIntegration() throws Exception {
        CommitConfig config = storeConfig.getCommit();

        QueueProgress queueProgress = context.getBean(QueueProgress.class);
        DispatchManager dispatchManager = new DispatchManager(
            config, queueProgress, commitLogFacade.getManager(), handlerManager);

        AtomicInteger counter = registerCountingHandler();

        dispatchManager.initialize();
        dispatchManager.start();

        Thread.sleep(100);

        dispatchManager.shutdown();
        Thread.sleep(100);

        assertEquals(0, counter.get(), "No events should be dispatched without commitLog data");
    }

    @Test
    void testEndToEndPipeline() throws Exception {
        List<String> dispatchedTopics = new CopyOnWriteArrayList<>();
        handlerManager.register(event -> dispatchedTopics.add(event.getMessageBO().getTopic()));

        CommitListener dispatcher = createCommitDispatcher();
        dispatcher.start();
        try {
            MessageBO messageBO = MessageMock.createMessage("E2E_TOPIC", 100);
            byte[] data = encode(messageBO);
            commitLogStore.insert(0, data, 0, data.length);

            CommitLog commitLog = commitLogFacade.getManager().selectByShard(0);
            awaitUntil(() -> dispatchedTopics.contains("E2E_TOPIC"), 10_000);

            assertTrue(dispatchedTopics.contains("E2E_TOPIC"),
                "dispatchedOffset=" + dispatcher.getDispatchedOffset());
            assertEquals(commitLog.getMaxOffset(), dispatcher.getDispatchedOffset());
        } finally {
            dispatcher.shutdown();
            Thread.sleep(50);
        }
    }

    @Test
    void testHandlerCapturesEventData() {
        List<CommitEvent> capturedEvents = new CopyOnWriteArrayList<>();
        handlerManager.register(capturedEvents::add);

        MessageBO message = MessageMock.createMessage("CAPTURE_TOPIC", 100);
        CommitEvent event = CommitEvent.of(message);

        handlerManager.handle(event);

        assertEquals(1, capturedEvents.size());
        assertEquals("CAPTURE_TOPIC", capturedEvents.get(0).getMessageBO().getTopic());
        assertEquals(0, capturedEvents.get(0).getMessageBO().getCommitShard());
    }

    @Test
    void testMultipleHandlersReceiveAllEvents() {
        List<String> handler1Topics = new CopyOnWriteArrayList<>();
        List<String> handler2Topics = new CopyOnWriteArrayList<>();

        handlerManager.register(event -> handler1Topics.add(event.getMessageBO().getTopic()));
        handlerManager.register(event -> handler2Topics.add(event.getMessageBO().getTopic()));

        for (int i = 0; i < 3; i++) {
            handlerManager.handle(CommitEvent.of(MessageMock.createMessage("TOPIC_" + i, 100)));
        }

        assertEquals(3, handler1Topics.size());
        assertEquals(3, handler2Topics.size());
    }

    /**
     * shutdown() encodes the dispatched offset of the shard and persists it
     * into the queue progress, the offset the next start restores from.
     */
    @Test
    void testShutdownPersistsDispatchedOffset() throws Exception {
        QueueProgress progress = context.getBean(QueueProgress.class);
        assertEquals(0L, progress.getDispatchedOffset(0), "dispatchedOffset is 0 before any checkpoint");

        CommitListener dispatcher = createCommitDispatcher();
        dispatcher.setDispatchedOffset(500L);
        dispatcher.start();
        try {
            Thread.sleep(100);
        } finally {
            dispatcher.shutdown();
        }

        // shard 0 with maxShardingNumber 1: the encoded offset equals the raw one
        assertEquals(500L, progress.getDispatchedOffset(0));
    }

    @Test
    void testDispatchedOffsetRecalibratedByQueueProgress() throws Exception {
        QueueProgress progress = context.getBean(QueueProgress.class);

        CommitLog commitLog = commitLogFacade.getManager().selectByShard(0);
        MessageBO messageBO = MessageMock.createMessage("RECAL_TOPIC", 100);
        byte[] data = encode(messageBO);
        commitLogStore.insert(0, data, 0, data.length);
        long maxOffset = commitLog.getMaxOffset();

        // the slowest queue record sits behind the dispatched offset
        progress.updateQueueCommitOffset("RECAL_TOPIC", 0, maxOffset);
        progress.updateDispatchedOffset(maxOffset + 1);
        progress.recoverDispatchedOffset();

        // shard 0 with maxShardingNumber 1: the encoded offset equals the raw one
        assertEquals(maxOffset, progress.getDispatchedOffset(0));

        CommitListener dispatcher = createCommitDispatcher();
        assertEquals(maxOffset, dispatcher.getDispatchedOffset());
    }

    @Test
    void testDispatchManagerLifecycleWithRealCommitLog() throws Exception {
        CommitConfig config = storeConfig.getCommit();

        QueueProgress queueProgress = context.getBean(QueueProgress.class);
        DispatchManager dispatchManager = new DispatchManager(
            config, queueProgress, commitLogFacade.getManager(), handlerManager);

        dispatchManager.initialize();
        dispatchManager.start();

        Thread.sleep(100);

        dispatchManager.shutdown();
        Thread.sleep(100);
    }

    // ==================== Batch Dispatch ====================

    @Test
    void testDispatchesBacklogInBatch() throws Exception {
        AtomicInteger counter = registerCountingHandler();
        CommitListener dispatcher = createCommitDispatcher();
        CommitLog commitLog = commitLogFacade.getManager().selectByShard(0);

        // all the records fit into the first mapped file
        byte[] data = encode(MessageMock.createMessage());
        int count = MMAP_FILE_SIZE / data.length - 10;
        for (int i = 0; i < count; i++) {
            // the raw insert puts the record AT the offset: the backlog is written back to back
            commitLogStore.insert(commitLog.getMaxOffset(), data, 0, data.length);
        }
        assertEquals(1, ((FileCommitLog) commitLog).getMappedFileQueue().size());

        dispatcher.start();
        try {
            awaitUntil(() -> counter.get() >= count, 30_000);

            assertEquals(count, counter.get(), "dispatchedOffset=" + dispatcher.getDispatchedOffset());
            assertEquals(commitLog.getMaxOffset(), dispatcher.getDispatchedOffset());
        } finally {
            dispatcher.shutdown();
            Thread.sleep(50);
        }
    }

    @Test
    void testRollsToNextFileOverUnwrittenTail() throws Exception {
        AtomicInteger counter = registerCountingHandler();
        CommitListener dispatcher = createCommitDispatcher();
        CommitLog commitLog = commitLogFacade.getManager().selectByShard(0);

        dispatcher.start();
        try {
            // fill the first file except a tail too small for the next message
            insert(MessageMock.createMessage(64 * 1024), 15);
            assertEquals(1, ((FileCommitLog) commitLog).getMappedFileQueue().size());

            // it does not fit into the tail: a new file is created, the tail stays unwritten
            insert(MessageMock.createMessage(100 * 1024), 1);
            assertEquals(2, ((FileCommitLog) commitLog).getMappedFileQueue().size());
            insert(MessageMock.createMessage(), 3);

            awaitUntil(() -> counter.get() >= 19, 10_000);

            assertEquals(19, counter.get(), "dispatchedOffset=" + dispatcher.getDispatchedOffset());
            assertTrue(dispatcher.getDispatchedOffset() > MMAP_FILE_SIZE);
            assertEquals(commitLog.getMaxOffset(), dispatcher.getDispatchedOffset());
        } finally {
            dispatcher.shutdown();
            Thread.sleep(50);
        }
    }

    @Test
    void testKeepsOffsetOnIncompleteRecord() throws Exception {
        AtomicInteger counter = registerCountingHandler();
        CommitListener dispatcher = createCommitDispatcher();

        byte[] data = encode(MessageMock.createMessage());
        byte[] truncated = new byte[data.length - 10];
        System.arraycopy(data, 0, truncated, 0, truncated.length);
        commitLogStore.insert(0, truncated, 0, truncated.length);

        dispatcher.start();
        Thread.sleep(200);
        dispatcher.shutdown();
        Thread.sleep(50);

        assertEquals(0, counter.get());
        assertEquals(0, dispatcher.getDispatchedOffset());
    }

    private byte[] encode(MessageBO messageBO) {
        ByteBuffer encoded = new MessageEncoder(storeConfig.getMessage()).encode(messageBO);
        byte[] data = new byte[encoded.remaining()];
        encoded.get(data);
        return data;
    }

    private void insert(MessageBO messageBO, int count) throws Exception {
        CommitLog commitLog = commitLogFacade.getManager().selectByShard(0);
        for (int i = 0; i < count; i++) {
            assertTrue(commitLog.insert(messageBO).get().isSuccess());
        }
    }

    private static void awaitUntil(Supplier<Boolean> condition, long timeoutMillis) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (!condition.get() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }
    }
}
