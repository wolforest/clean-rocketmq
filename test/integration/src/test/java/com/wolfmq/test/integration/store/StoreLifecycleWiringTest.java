package com.wolfmq.test.integration.store;

import com.wolfmq.common.server.store.StoreState;
import com.wolfmq.test.integration.Await;
import com.wolfmq.test.integration.StoreProcess;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * the store lifecycle as other processes observe it: the serving flag, the
 * abort file, and whether the next start may trust the checkpoint
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StoreLifecycleWiringTest {

    private static final String DISPATCH_THREAD_PREFIX = "CommitListener-";

    @TempDir
    Path tempDir;

    @Test
    void initialize_ShouldNotServe_AndStart_ShouldServe_UntilShutdown() throws Exception {
        Set<String> dispatchThreadsBefore = dispatchThreads();

        StoreProcess store = StoreProcess.create(tempDir.resolve("serving"));
        StoreState state;
        try {
            store.initialize();
            state = store.context().getBean(StoreState.class);

            assertFalse(state.isServing(), "initialize() must not serve yet");
            assertFalse(Files.exists(store.abortFile()), "the abort file is created by start()");

            store.start();

            assertTrue(state.isServing());
            assertTrue(Files.exists(store.abortFile()), "the abort file exists while running");
            Await.until("the store rpc port of the running store", () -> isRpcPortOpen(store));
        } finally {
            store.shutdown();
        }

        assertFalse(state.isServing());
        assertFalse(Files.exists(store.abortFile()), "a clean shutdown removes the abort file");
        assertEquals(dispatchThreadsBefore, dispatchThreads(), "dispatch threads left behind");
    }

    @Test
    void restartAfterCleanShutdown_ShouldBeMarkedClean() throws Exception {
        StoreProcess first = StoreProcess.create(tempDir.resolve("clean-restart"));
        first.initialize();
        first.start();
        first.shutdown();
        assertFalse(Files.exists(first.abortFile()));

        StoreProcess second = first.reopen();
        try {
            second.initialize();
            assertTrue(second.context().getBean(StoreState.class).isShutdownSuccessfully());
            second.start();
        } finally {
            second.shutdown();
        }
    }

    @Test
    void restartBehindALeftOverAbortFile_ShouldBeMarkedUnclean() throws Exception {
        StoreProcess first = StoreProcess.create(tempDir.resolve("unclean-restart"));
        first.initialize();
        first.start();
        first.shutdown();

        // what a crash leaves behind: the abort file of the running process
        Files.writeString(first.abortFile(), "crashed");

        StoreProcess second = first.reopen();
        try {
            second.initialize();
            assertFalse(second.context().getBean(StoreState.class).isShutdownSuccessfully(),
                "an abort file means the previous run did not shut down cleanly");
            second.start();
            assertTrue(Files.exists(second.abortFile()));
        } finally {
            second.shutdown();
        }
        assertFalse(Files.exists(second.abortFile()));
    }

    /**
     * StoreConfig.setRootDir recreates the StorePath (commit ff0ebeaff) and the yml
     * loader binds through the setter (snakeyaml loadAs), so a store with its own
     * rootDir gets its directories: checkpoint saves work and Store.shutdown() no
     * longer throws before releasing the locks.
     *
     * <p>this replaces knownGap_WithItsOwnRootDir_TheStoreNeverGetsItsCheckpointDirectory,
     * which failed on 2026-12-18 because the gap it guarded was gone - the conversion
     * it asked for.
     */
    @Test
    void rootDirFromYml_ShouldGetItsStoreDirectoriesCreated() throws Exception {
        StoreProcess store = StoreProcess.create(tempDir.resolve("root-dir-from-yml"), false);
        try {
            store.initialize();

            assertTrue(Files.exists(store.rootDir().resolve("checkpoint")));
            assertTrue(Files.exists(store.rootDir().resolve("commitlog")));
            assertTrue(Files.exists(store.rootDir().resolve("config")));

            store.start();
        } finally {
            store.shutdown();
        }
        assertFalse(Files.exists(store.abortFile()), "a clean shutdown removes the abort file");
    }

    /**
     * known gap: NettyServer.shutdown() only shuts its event loop groups down gracefully;
     * it never closes the listening channel and does not wait for them, so the remoting
     * port stays bound long after Store.shutdown() returned (measured: still bound after
     * 60 s). a process exit hides this, in-process it leaks a port per started store.
     *
     * <p>netty's own quiet period is 2 s: a shutdown that really released the port has
     * done so well before the 5 s this test waits. when this is fixed, replace the test
     * with an assertion that the port is closed after shutdown.
     */
    @Test
    void knownGap_AfterShutdown_TheRemotingPortKeepsListening() throws Exception {
        StoreProcess store = StoreProcess.create(tempDir.resolve("port-after-shutdown"));
        store.initialize();
        store.start();
        try {
            Await.until("the store rpc port of the running store", () -> isRpcPortOpen(store));
        } finally {
            store.shutdown();
        }

        Thread.sleep(5_000);

        assertTrue(isRpcPortOpen(store), "the remoting port is closed after shutdown");
    }

    private static Set<String> dispatchThreads() {
        return Thread.getAllStackTraces().keySet().stream()
            .map(Thread::getName)
            .filter(name -> name.startsWith(DISPATCH_THREAD_PREFIX))
            .collect(Collectors.toSet());
    }

    /**
     * the remoting server binds host:port, where host is the store's own address
     * (the local network address), not the loopback one
     */
    private static boolean isRpcPortOpen(StoreProcess store) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(store.storeConfig().getHost(), store.port()), 500);
            return true;
        } catch (IOException e) {
            return false;
        }
    }
}
