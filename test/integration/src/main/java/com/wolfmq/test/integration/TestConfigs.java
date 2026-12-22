package com.wolfmq.test.integration;

import com.wolfmq.common.config.store.StorePath;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * the smallest working broker.yml / store.yml, the same shape as
 * BrokerBootstrapSmokeTest: random ports and a temporary rootDir.
 */
public final class TestConfigs {

    private TestConfigs() {
    }

    /**
     * no registry address, so the broker registers itself nowhere
     */
    public static void writeBrokerConfig(Path confDir, int brokerPort) {
        write(confDir.resolve("broker.yml"),
            "port: " + brokerPort + "\n"
            + "registryAddress: \"\"\n"
        );
    }

    /**
     * registryAddress points at a port nothing listens on.
     *
     * <p>the default is 127.0.0.1:9876 and a store with the default groupNo is a
     * master, so a store started with default config registers itself at - and
     * heartbeats to - whatever registry happens to run there.
     */
    public static void writeStoreConfig(Path confDir, Path rootDir, int storePort) {
        write(confDir.resolve("store.yml"),
            "port: " + storePort + "\n"
            + "rootDir: " + rootDir.toAbsolutePath() + "\n"
            + "registryAddress: \"127.0.0.1:" + freePort() + "\"\n"
        );
    }

    /**
     * creates the store directories below rootDir the way the default directory gets them.
     *
     * <p>StorePath creates them in its constructor; since commit ff0ebeaff the rootDir
     * setter recreates the StorePath too, so a store booted from a yml rootDir gets
     * them through either path - this remains as belt and braces.
     */
    public static void createStoreDirectories(Path rootDir) {
        new StorePath(rootDir.toAbsolutePath().toString());
    }

    /**
     * a port that is free right now
     */
    public static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static Path write(Path path, String content) {
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, content);
            return path;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
