package com.wolfmq.common.domain.consumer.consume.pop;

import com.wolfmq.common.domain.consumer.consume.constant.ConsumeStrategy;
import com.wolfmq.common.server.broker.RequestContext;
import com.wolfmq.common.server.registry.heartbeat.SubscriptionData;
import com.wolfmq.common.domain.consumer.hook.PopFilter;
import java.io.Serializable;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PopRequest implements Serializable {
    private RequestContext requestContext;
    private long timeout;
    private String attemptId;

    private String topicName;
    private String consumerGroup;
    private String storeGroup;
    /**
     * valid queueId >= 0
     */
    @Builder.Default
    private int queueId = -1;

    private int maxNum;
    private long invisibleTime;
    private long pollTime;
    private long remainTime;

    private ConsumeStrategy consumeStrategy;

    private boolean autoRenew;
    private boolean fifo;
    private SubscriptionData subscriptionData;
    private PopFilter filter;
}
