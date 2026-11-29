package com.wolfmq.broker;

import apache.rocketmq.v2.MessagingServiceGrpc;
import apache.rocketmq.v2.QueryRouteRequest;
import apache.rocketmq.v2.QueryRouteResponse;
import apache.rocketmq.v2.Resource;
import cn.coderule.common.convention.service.LifecycleManager;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * boots a full broker with an embedded store from a temporary config directory
 * and verifies the gRPC serving path end to end.
 *
 * <p>this is the wiring guard for {@code ApplicationContext}: bean type, namespace
 * and initialization-order mistakes break the boot, and this test fails on them
 * instead of a silent production outage.
 */
class BrokerBootstrapSmokeTest {

    @TempDir
    Path tempDir;

    @Test
    @Timeout(120)
    void bootBrokerAndServeRpc() throws Exception {
        Path confDir = Files.createDirectories(tempDir.resolve("conf"));
        Path storeDir = Files.createDirectories(tempDir.resolve("store"));

        int brokerPort = freePort();
        int storePort = freePort();

        writeFile(confDir.resolve("broker.yml"),
            "port: " + brokerPort + "\n"
            + "registryAddress: \"\"\n"
        );
        writeFile(confDir.resolve("store.yml"),
            "port: " + storePort + "\n"
            + "rootDir: " + storeDir.toAbsolutePath() + "\n"
        );

        Broker broker = new Broker(new String[] {"-p", confDir.toAbsolutePath().toString()});
        // initialize() throws on any wiring failure; start() would System.exit instead
        broker.initialize();

        startComponents(broker);

        try {
            assertTrue(waitForPort(brokerPort, 30_000), "grpc server did not listen on port " + brokerPort);

            QueryRouteResponse response = queryRoute(brokerPort);
            assertNotNull(response, "no QueryRoute response");
            assertNotNull(response.getStatus(), "QueryRoute response has no status");
        } finally {
            broker.shutdown();
        }
    }

    /**
     * Broker.start() would System.exit on failure and register a shutdown hook,
     * so the test starts the component manager directly.
     */
    private void startComponents(Broker broker) throws Exception {
        Field field = Broker.class.getDeclaredField("componentManager");
        field.setAccessible(true);
        LifecycleManager manager = (LifecycleManager) field.get(broker);
        manager.start();
    }

    private QueryRouteResponse queryRoute(int port) {
        ManagedChannel channel = ManagedChannelBuilder
            .forAddress("127.0.0.1", port)
            .usePlaintext()
            .build();

        Metadata headers = new Metadata();
        headers.put(Metadata.Key.of("x-mq-client-id", Metadata.ASCII_STRING_MARSHALLER), "smoke-test@1");
        headers.put(Metadata.Key.of("x-mq-language", Metadata.ASCII_STRING_MARSHALLER), "JAVA");
        headers.put(Metadata.Key.of("x-mq-protocol", Metadata.ASCII_STRING_MARSHALLER), "v2");

        try {
            MessagingServiceGrpc.MessagingServiceBlockingV2Stub stub = MessagingServiceGrpc
                .newBlockingV2Stub(channel)
                .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers))
                .withDeadlineAfter(10, TimeUnit.SECONDS);

            return stub.queryRoute(
                QueryRouteRequest.newBuilder()
                    .setTopic(Resource.newBuilder().setName("SMOKE_TEST_TOPIC").build())
                    .build()
            );
        } catch (Exception e) {
            throw new IllegalStateException("QueryRoute failed: " + e.getMessage(), e);
        } finally {
            channel.shutdown();
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static boolean waitForPort(int port, long timeoutMillis) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (System.currentTimeMillis() < deadline) {
            try (Socket socket = new Socket("127.0.0.1", port)) {
                return true;
            } catch (IOException e) {
                Thread.sleep(200);
            }
        }

        return false;
    }

    private static void writeFile(Path path, String content) {
        try {
            Files.writeString(path, content);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
