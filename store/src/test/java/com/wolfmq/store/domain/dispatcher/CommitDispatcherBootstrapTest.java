package com.wolfmq.store.domain.dispatcher;

import com.wolfmq.common.domain.offset.QueueProgress;
import com.wolfmq.common.domain.offset.checkpoint.bakeup.CheckPoint;


import cn.coderule.common.convention.container.ApplicationContext;

import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.config.store.CommitConfig;
import com.wolfmq.common.domain.meta.service.TopicService;
import com.wolfmq.common.domain.offset.commitlog.OffsetCodec;
import com.wolfmq.common.testing.ConfigMock;
import com.wolfmq.store.domain.commitlog.file.CommitLogFactory;
import com.wolfmq.store.domain.commitlog.file.CommitLogManager;
import com.wolfmq.store.domain.dispatcher.dispatch.DispatchManager;
import com.wolfmq.store.domain.commitlog.file.FileCommitLog;
import com.wolfmq.store.server.bootstrap.StoreCheckpoint;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CommitDispatcherBootstrapTest {
    protected ApplicationContext context = new ApplicationContext();

    @BeforeEach
    void setUp() {
    }

    @AfterEach
    void tearDown() {
    }

    @Test
    void initialize_ShouldRegisterDispatchManagerAndHandlerManager(@TempDir Path anotherDir) throws Exception {
        DispatcherBootstrap bootstrap = prepareBootstrap(anotherDir);
        bootstrap.initialize();

        DispatchManager dispatchManager = context.getBean(DispatchManager.class);
        assertNotNull(dispatchManager);

        CommitHandlerManager handlerManager = context.getBean(CommitHandlerManager.class);
        assertNotNull(handlerManager);
    }

    @Test
    void initialize_ShouldCreateListeners(@TempDir Path anotherDir) throws Exception {
        StoreConfig storeConfig = ConfigMock.createStoreConfig(anotherDir.toString());
        CommitConfig commitConfig = storeConfig.getCommit();

        DispatcherBootstrap bootstrap = prepareBootstrap(anotherDir);
        bootstrap.initialize();

        DispatchManager dispatchManager = context.getBean(DispatchManager.class);
        assertEquals(commitConfig.getShardingNumber(), dispatchManager.getDispatcherList().size());
    }

    @Test
    void start_ShouldStartListenerThreads(@TempDir Path anotherDir) throws Exception {
        StoreConfig storeConfig = ConfigMock.createStoreConfig(anotherDir.toString());
        CommitConfig commitConfig = storeConfig.getCommit();

        DispatcherBootstrap bootstrap = prepareBootstrap(anotherDir);
        bootstrap.initialize();
        try {
            bootstrap.start();

            assertEquals(commitConfig.getShardingNumber(), countThreads("CommitDispatcher-"));
            assertTrue(awaitThread("CommitDispatcher-"));
        } finally {
            bootstrap.shutdown();
        }
    }

    private DispatcherBootstrap prepareBootstrap(Path dir) {
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir.toString());

        context.register(storeConfig);
        StoreCheckpoint __cp = new StoreCheckpoint(dir.toString()); context.register(__cp, CheckPoint.class);

        QueueProgress queueProgress = mock(QueueProgress.class);
        when(queueProgress.getDispatchedOffset(anyInt())).thenReturn(-1L);
        context.register(queueProgress, QueueProgress.class);

        TopicService topicService = mock(TopicService.class);
        context.register(topicService, TopicService.class);

        CommitLogFactory logFactory = mock(CommitLogFactory.class);
        // CommitDispatcher casts the commitLog to FileCommitLog
        FileCommitLog commitLog = mock(FileCommitLog.class);
        // shutdown() encodes the dispatched offset before it is persisted
        when(commitLog.getOffsetCodec()).thenReturn(
            new OffsetCodec(storeConfig.getCommit().getMaxShardingNumber()));
        when(logFactory.createByShardId(anyInt())).thenReturn(commitLog);

        CommitLogManager logManager = new CommitLogManager(storeConfig.getCommit(), logFactory);
        context.register(logManager);

        return new DispatcherBootstrap(context);
    }

    private int countThreads(String namePrefix) {
        int count = 0;
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if (thread.getName().startsWith(namePrefix)) {
                count++;
            }
        }
        return count;
    }

    private boolean awaitThread(String namePrefix) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            if (countThreads(namePrefix) > 0) {
                return true;
            }
            Thread.sleep(50);
        }
        return false;
    }
}
