
package com.wolfmq.common.domain.meta.subscription;

import com.wolfmq.common.foundation.constant.MQConstants;
import java.io.Serializable;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
public class SubscriptionGroup implements Serializable {

    private String groupName;

    @Builder.Default
    private boolean consumeEnable = true;
    @Builder.Default
    private boolean consumeFromMinEnable = true;
    @Builder.Default
    private boolean consumeBroadcastEnable = true;
    @Builder.Default
    private boolean consumeMessageOrderly = false;
    @Builder.Default
    private int retryQueueNums = 1;
    @Builder.Default
    private int retryMaxTimes = 16;
    @Builder.Default
    private GroupRetryPolicy groupRetryPolicy = new GroupRetryPolicy();
    @Builder.Default
    private long brokerId = MQConstants.MASTER_ID;
    @Builder.Default
    private long whichBrokerWhenConsumeSlowly = 1;

    @Builder.Default
    private boolean notifyConsumerIdsChangedEnable = true;

    @Builder.Default
    private int groupSysFlag = 0;

    // Only valid for push consumer
    @Builder.Default
    private int consumeTimeoutMinute = 15;

    private Set<SimpleSubscriptionData> subscriptionDataSet;

    @Builder.Default
    private Map<String, String> attributes = new HashMap<>();
}
