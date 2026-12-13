package com.wolfmq.store.domain.dispatcher;

import com.wolfmq.common.domain.offset.QueueProgress;


import cn.coderule.common.convention.container.ApplicationContext;

import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.config.store.CommitConfig;
import com.wolfmq.common.domain.offset.commitlog.OffsetCodec;
import com.wolfmq.common.testing.ConfigMock;
import com.wolfmq.store.domain.commitlog.file.CommitLogFactory;
import com.wolfmq.store.domain.commitlog.file.CommitLogManager;
import com.wolfmq.store.domain.dispatcher.dispatch.DispatchManager;
import com.wolfmq.store.domain.commitlog.file.FileCommitLog;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CommitListenerBootstrapTest {
    private static final String LISTENER_THREAD_PREFIX = "CommitListener-";

    protected ApplicationContext context = new ApplicationContext();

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

        // other test classes may leave threads with the same name behind, count the delta
        int baseline = countThreads(LISTENER_THREAD_PREFIX);
        try {
            bootstrap.start();

            assertEquals(commitConfig.getShardingNumber(),
                countThreads(LISTENER_THREAD_PREFIX) - baseline);
            assertTrue(awaitThread(LISTENER_THREAD_PREFIX, baseline));
        } finally {
            bootstrap.shutdown();
        }
    }

    private DispatcherBootstrap prepareBootstrap(Path dir) {
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir.toString());

        context.register(storeConfig);

        QueueProgress queueProgress = mock(QueueProgress.class);
        when(queueProgress.getDispatchedOffset(anyInt())).thenReturn(-1L);
        context.register(queueProgress, QueueProgress.class);

        CommitLogFactory logFactory = mock(CommitLogFactory.class);
        // CommitListener casts the commitLog to FileCommitLog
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

    private boolean awaitThread(String namePrefix, int baseline) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            if (countThreads(namePrefix) > baseline) {
                return true;
            }
            Thread.sleep(50);
        }
        return false;
    }
}
