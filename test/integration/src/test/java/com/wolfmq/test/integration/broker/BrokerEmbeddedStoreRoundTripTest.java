package com.wolfmq.test.integration.broker;

import apache.rocketmq.v2.MessagingServiceGrpc;
import apache.rocketmq.v2.QueryRouteRequest;
import apache.rocketmq.v2.QueryRouteResponse;
import apache.rocketmq.v2.Resource;
import com.wolfmq.common.domain.consumer.consume.dto.MessageRequest;
import com.wolfmq.common.domain.meta.topic.utils.TopicValidator;
import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.domain.message.enums.MessageStatus;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueRequest;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueResult;
import com.wolfmq.common.testing.MessageMock;
import com.wolfmq.test.integration.BrokerProcess;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * the broker -> store dependency at runtime. the embedded store runs inside the
 * broker process; the broker reaches it through the infra.store facade, which
 * is the path the domain layer takes.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BrokerEmbeddedStoreRoundTripTest {

    private static final int QUEUE_ID = 0;
    private static final int MESSAGE_SIZE = 128;

    /**
     * a system topic, registered by every booted store
     */
    private static final String TOPIC = TopicValidator.RMQ_SYS_SELF_TEST_TOPIC;

    @TempDir
    static Path tempDir;

    private BrokerProcess broker;
    private com.wolfmq.broker.infra.store.MQStore mqStore;

    @BeforeAll
    void bootBroker() throws Exception {
        broker = BrokerProcess.create(tempDir);
        broker.initialize();
        broker.start();
        mqStore = broker.context().getBean(com.wolfmq.broker.infra.store.MQStore.class);
    }

    @AfterAll
    void shutdownBroker() throws Exception {
        broker.shutdown();
    }

    @Test
    @Timeout(120)
    void grpc_ShouldServeQueryRoute() throws Exception {
        assertTrue(isListening(broker.port()), "grpc server did not listen on port " + broker.port());

        QueryRouteResponse response = queryRoute(broker.port());
        assertNotNull(response, "no QueryRoute response");
        assertNotNull(response.getStatus(), "QueryRoute response has no status");
    }

    /**
     * through the broker's facade, a message reaches the commitlog of the embedded
     * store and is read back from it. the dispatch into the consume queue is the
     * store's own chain and is covered by StoreMessageRoundTripTest.
     */
    @Test
    void storeFacade_ShouldWriteToAndReadFromTheEmbeddedStore() {
        MessageBO sent = MessageMock.createMessage(TOPIC, MESSAGE_SIZE, QUEUE_ID, -1);
        sent.setQueueId(QUEUE_ID);
        EnqueueResult result = mqStore.enqueue(EnqueueRequest.create(sent));
        assertTrue(result.isSuccess(), () -> "enqueue failed: " + result.getStatus());

        MessageBO read = mqStore.getMessage(
            MessageRequest.builder().offset(result.getCommitOffset()).build()
        ).getMessage();

        assertNotNull(read, "the message is not readable at its commit offset");
        assertEquals(MessageStatus.FOUND, read.getStatus());
        assertArrayEquals(sent.getBody(), read.getBody());
    }

    private static QueryRouteResponse queryRoute(int port) {
        ManagedChannel channel = ManagedChannelBuilder
            .forAddress("127.0.0.1", port)
            .usePlaintext()
            .build();

        Metadata headers = new Metadata();
        headers.put(Metadata.Key.of("x-mq-client-id", Metadata.ASCII_STRING_MARSHALLER), "integration-test@1");
        headers.put(Metadata.Key.of("x-mq-language", Metadata.ASCII_STRING_MARSHALLER), "JAVA");
        headers.put(Metadata.Key.of("x-mq-protocol", Metadata.ASCII_STRING_MARSHALLER), "v2");

        try {
            MessagingServiceGrpc.MessagingServiceBlockingV2Stub stub = MessagingServiceGrpc
                .newBlockingV2Stub(channel)
                .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers))
                .withDeadlineAfter(10, TimeUnit.SECONDS);

            return stub.queryRoute(
                QueryRouteRequest.newBuilder()
                    .setTopic(Resource.newBuilder().setName("INTEGRATION_TEST_TOPIC").build())
                    .build()
            );
        } catch (Exception e) {
            throw new IllegalStateException("QueryRoute failed: " + e.getMessage(), e);
        } finally {
            channel.shutdown();
        }
    }

    private static boolean isListening(int port) {
        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress("127.0.0.1", port), 500);
                return true;
            } catch (IOException e) {
                try {
                    Thread.sleep(200);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        return false;
    }
}
