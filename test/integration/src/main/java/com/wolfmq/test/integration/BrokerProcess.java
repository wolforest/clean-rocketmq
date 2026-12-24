package com.wolfmq.test.integration;

import cn.coderule.common.arch.container.ApplicationContext;
import cn.coderule.common.arch.component.LifecycleManager;
import com.wolfmq.broker.server.ComponentRegister;
import com.wolfmq.broker.server.bootstrap.ContextInitializer;
import com.wolfmq.common.foundation.constant.ContextNamespace;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * a broker with an embedded store, started through the same steps as
 * Broker.initialize() / start() / shutdown().
 *
 * <p>the ApplicationContext is created here instead of inside Broker, so tests
 * can look at what each step registered; and start() only starts the component
 * manager, because Broker.start() would System.exit and add a shutdown hook.
 * BrokerBootstrapSmokeTest stays the guard for Broker itself.
 */
public final class BrokerProcess {

    private final ApplicationContext context = new ApplicationContext(ContextNamespace.APP);
    private final String[] args;
    private final int port;

    private LifecycleManager components;

    private BrokerProcess(String[] args, int port) {
        this.args = args;
        this.port = port;
    }

    /**
     * writes broker.yml and the store.yml of the embedded store; nothing is initialized yet
     */
    public static BrokerProcess create(Path tempDir) {
        try {
            Path confDir = Files.createDirectories(tempDir.resolve("conf"));
            Path storeRootDir = Files.createDirectories(tempDir.resolve("store"));
            TestConfigs.createStoreDirectories(storeRootDir);
            int port = TestConfigs.freePort();
            TestConfigs.writeBrokerConfig(confDir, port);
            TestConfigs.writeStoreConfig(confDir, storeRootDir, TestConfigs.freePort());
            return new BrokerProcess(new String[] {"-p", confDir.toAbsolutePath().toString()}, port);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * the three steps of Broker.initialize()
     */
    public void initialize() throws Exception {
        ContextInitializer.init(args, context);
        components = new ComponentRegister(context).register();
        components.initialize();
    }

    public void start() throws Exception {
        components.start();
    }

    /**
     * the order of Broker.shutdown(): cleanup, then shutdown in reverse registration order
     */
    public void shutdown() throws Exception {
        components.cleanup();
        components.shutdown();
    }

    public ApplicationContext context() {
        return context;
    }

    /**
     * the gRPC port
     */
    public int port() {
        return port;
    }

    public ContextSnapshots snapshot() {
        return ContextSnapshots.of(context, ContextNamespace.APP, ContextNamespace.API);
    }
}
