package com.wolfmq.test.integration;

import cn.coderule.common.arch.container.ApplicationContext;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.foundation.constant.ContextNamespace;
import com.wolfmq.store.Store;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * a standalone store started through its public lifecycle
 * ({@code new Store(args)} then initialize / start / shutdown), in a temporary
 * directory and on a free port. no reflection is needed: Store exposes its
 * ApplicationContext through {@link Store#getContext()}.
 */
public final class StoreProcess {

    private final Path confDir;
    private final Path rootDir;
    private final int port;
    private final Store store;

    private StoreProcess(Path confDir, Path rootDir, int port, Store store) {
        this.confDir = confDir;
        this.rootDir = rootDir;
        this.port = port;
        this.store = store;
    }

    /**
     * writes the config and constructs the store; nothing is initialized yet
     */
    public static StoreProcess create(Path tempDir) {
        return create(tempDir, true);
    }

    /**
     * @param createStoreDirectories false reproduces what a process start does: the
     *        directories below a rootDir from store.yml are not created
     */
    public static StoreProcess create(Path tempDir, boolean createStoreDirectories) {
        try {
            Path confDir = Files.createDirectories(tempDir.resolve("conf"));
            Path rootDir = Files.createDirectories(tempDir.resolve("store"));
            if (createStoreDirectories) {
                TestConfigs.createStoreDirectories(rootDir);
            }
            return withConfig(confDir, rootDir, TestConfigs.freePort(), true);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * starts another store on the config and data directory of this one; the
     * caller has to make sure this one is shut down
     */
    public StoreProcess reopen() {
        return withConfig(confDir, rootDir, port, false);
    }

    private static StoreProcess withConfig(Path confDir, Path rootDir, int port, boolean writeConfig) {
        if (writeConfig) {
            TestConfigs.writeStoreConfig(confDir, rootDir, port);
        }
        return new StoreProcess(confDir, rootDir, port, new Store(new String[] {"-p", confDir.toAbsolutePath().toString()}));
    }

    public void initialize() throws Exception {
        store.initialize();
    }

    public void start() throws Exception {
        store.start();
    }

    public void shutdown() throws Exception {
        store.shutdown();
    }

    public ApplicationContext context() {
        return store.getContext();
    }

    public StoreConfig storeConfig() {
        return context().getBean(StoreConfig.class);
    }

    public int port() {
        return port;
    }

    /**
     * the rootDir from store.yml
     */
    public Path rootDir() {
        return rootDir;
    }

    /**
     * the rocketmq style abort file: present while running, removed by a clean
     * shutdown, so its presence at startup means the previous run crashed
     */
    public Path abortFile() {
        return Path.of(storeConfig().getPath().getAbortFile());
    }

    public ContextSnapshots snapshot() {
        return ContextSnapshots.of(context(), ContextNamespace.APP, ContextNamespace.API);
    }
}
