package com.wolfmq.broker.infra.remote;

import com.wolfmq.common.config.server.BrokerConfig;
import com.wolfmq.common.domain.consumer.ack.broker.AckResult;
import com.wolfmq.common.domain.consumer.ack.store.AckMessage;
import com.wolfmq.common.domain.consumer.ack.store.CheckPointRequest;
import com.wolfmq.common.domain.consumer.ack.store.OffsetRequest;
import com.wolfmq.common.domain.consumer.consume.dto.MessageRequest;
import com.wolfmq.common.domain.consumer.consume.dto.MessageResult;
import com.wolfmq.common.domain.consumer.consume.dto.QueueRequest;
import com.wolfmq.common.domain.consumer.consume.dto.QueueResult;
import com.wolfmq.common.domain.messagequeue.dto.DequeueRequest;
import com.wolfmq.common.domain.messagequeue.dto.DequeueResult;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueRequest;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueResult;
import com.wolfmq.rpc.common.rpc.RpcClient;
import com.wolfmq.rpc.store.facade.MQFacade;
import java.util.concurrent.CompletableFuture;

@Deprecated
public class NoopMQStore extends RemoteMQStore implements MQFacade {
    public static final RemoteMQStore INSTANCE = new NoopMQStore(null, null, null);

    public NoopMQStore(BrokerConfig brokerConfig, RemoteLoadBalance loadBalance,
        RpcClient rpcClient) {
        super(brokerConfig, loadBalance, rpcClient);
    }

    @Override
    public EnqueueResult enqueue(EnqueueRequest request) {
        return null;
    }

    @Override
    public CompletableFuture<EnqueueResult> enqueueAsync(EnqueueRequest request) {
        return null;
    }

    @Override
    public DequeueResult dequeue(DequeueRequest request) {
        return null;
    }

    @Override
    public CompletableFuture<DequeueResult> dequeueAsync(DequeueRequest request) {
        return null;
    }

    @Override
    public DequeueResult get(DequeueRequest request) {
        return null;
    }

    @Override
    public MessageResult getMessage(MessageRequest request) {
        return null;
    }

    @Override
    public void addCheckPoint(CheckPointRequest request) {

    }

    @Override
    public void ack(AckMessage request) {

    }

    @Override
    public AckResult changeInvisible(AckMessage request) {
        return null;
    }

    @Override
    public long getBufferedOffset(OffsetRequest request) {
        return 0;
    }

    @Override
    public QueueResult getMinOffset(QueueRequest request) {
        return null;
    }

    @Override
    public QueueResult getMaxOffset(QueueRequest request) {
        return null;
    }
}
