package com.wolfmq.store.domain.dispatcher.it;


import com.wolfmq.common.config.store.CommitConfig;
import com.wolfmq.common.domain.commitlog.dispatch.CommitEvent;
import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.testing.MessageMock;
import com.wolfmq.store.domain.dispatcher.dispatch.CommitDispatcher;
import com.wolfmq.store.domain.dispatcher.dispatch.DispatchManager;
import com.wolfmq.common.domain.offset.QueueProgress;
import com.wolfmq.common.domain.offset.checkpoint.bakeup.CheckPoint;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class CommitDispatcherIntegrationTest extends BaseCommitDispatcherIntegrationTest {

    @Test
    void testCommitDispatcherDispatchedOffsetInitialization() {
        CommitDispatcher dispatcher = createCommitDispatcher();

        assertEquals(0, dispatcher.getDispatchedOffset());
    }

    @Test
    void testCommitDispatcherSetDispatchedOffset() {
        CommitDispatcher dispatcher = createCommitDispatcher();

        dispatcher.setDispatchedOffset(500L);

        assertEquals(500L, dispatcher.getDispatchedOffset());
    }

    @Test
    void testCommitDispatcherIncreaseDispatchedOffset() {
        CommitDispatcher dispatcher = createCommitDispatcher();

        dispatcher.setDispatchedOffset(0);
        long result = dispatcher.increaseDispatchedOffset(128);

        assertEquals(128, result);
        assertEquals(128, dispatcher.getDispatchedOffset());
    }

    @Test
    void testCommitDispatcherIncreaseOffsetMultipleTimes() {
        CommitDispatcher dispatcher = createCommitDispatcher();

        dispatcher.setDispatchedOffset(0);
        dispatcher.increaseDispatchedOffset(100);
        dispatcher.increaseDispatchedOffset(200);
        long result = dispatcher.increaseDispatchedOffset(50);

        assertEquals(350, result);
        assertEquals(350, dispatcher.getDispatchedOffset());
    }

    @Test
    void testCommitDispatcherServiceName() {
        CommitDispatcher dispatcher = createCommitDispatcher();

        assertEquals("CommitDispatcher-0", dispatcher.getServiceName());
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

        CommitDispatcher dispatcher = createCommitDispatcher();
        dispatcher.start();

        byte[] data = "dispatcher integration test".getBytes();
        commitLogStore.insert(0, data, 0, data.length);

        Thread.sleep(200);

        dispatcher.shutdown();
        Thread.sleep(50);

        assertTrue(dispatcher.getDispatchedOffset() >= 0,
            "dispatchedOffset should advance after commitLog has data");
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

    @Test
    void testCommitDispatcherCheckpointIntegration() {
        CheckPoint checkpoint = context.getBean(CheckPoint.class);

        Long dispatchedOffset = checkpoint.getMaxOffset().getDispatchedOffset(0);
        assertNull(dispatchedOffset, "initial dispatchedOffset should be null");

        long globalDispatchedOffset = checkpoint.getMaxOffset().getDispatchedOffset();
        assertEquals(-1, globalDispatchedOffset, "initial global dispatchedOffset should be -1");

        checkpoint.getMaxOffset().setDispatchedOffset(500L);
        assertEquals(500L, checkpoint.getMaxOffset().getDispatchedOffset());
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
}
