package com.wolfmq.broker.domain.timer;

import com.wolfmq.common.config.business.TimerConfig;
import com.wolfmq.common.config.server.BrokerConfig;
import com.wolfmq.common.foundation.constant.code.InvalidCode;
import com.wolfmq.common.foundation.exception.InvalidRequestException;
import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.domain.producer.ProduceContext;
import com.wolfmq.common.domain.producer.hook.ProduceHook;
import lombok.extern.slf4j.Slf4j;

import static com.wolfmq.common.domain.timer.model.TimerConstants.TIMER_TOPIC;

@Slf4j
public class TimerHook implements ProduceHook {
    private final TimerConfig timerConfig;

    public TimerHook(BrokerConfig brokerConfig) {
        this.timerConfig = brokerConfig.getTimer();
    }

    @Override
    public String hookName() {
        return TimerHook.class.getSimpleName();
    }

    @Override
    public void preProduce(ProduceContext context) {
        MessageBO messageBO = context.getMessageBO();
        if (!messageBO.isNormalOrCommitMessage()) {
            return;
        }

        if (isTimerTopic(messageBO)) {
            return;
        }

        if (!hasTimerProperty(messageBO)) {
            return;
        }

        transformMessage(context);
    }

    @Override
    public void postProduce(ProduceContext context) {

    }

    private boolean isTimerTopic(MessageBO msg) {
        return TIMER_TOPIC.equals(msg.getTopic());
    }

    private boolean hasTimerProperty(MessageBO msg) {
        if (isTimerTopic(msg) || msg.getTimeout() > 0) {
            return false;
        }

        return msg.getDeliverTime() > 0 || msg.getDelayTime() > 0;
    }

    private void transformMessage(ProduceContext context) {
        MessageBO messageBO = context.getMessageBO();
        long deliverTime = getDeliverTime(messageBO);

        validateDeliverTime(deliverTime);
        deliverTime = formatDeliverTime(deliverTime);

        messageBO.setTimeout(deliverTime);
        messageBO.setSystemQueue(TIMER_TOPIC, 0);

        messageBO.initPropertiesString();
    }

    private long formatDeliverTime(long deliverTime) {
        int precision = timerConfig.getPrecision();
        if (deliverTime % precision == 0) {
            deliverTime -= precision;
        } else {
            deliverTime = (deliverTime / precision) * precision;
        }

        return deliverTime;
    }

    private void validateDeliverTime(long deliverTime) {
        long maxDelayTime = (long) timerConfig.getMaxDelayTime() * timerConfig.getPrecision();
        long delayTime = deliverTime - System.currentTimeMillis();
        if (delayTime <= maxDelayTime) {
            return;
        }

        log.error("message delay time is too large {}", delayTime);
        throw new InvalidRequestException(
            InvalidCode.ILLEGAL_DELIVERY_TIME,
            "message delay time is too large"
        );
    }

    private long getDeliverTime(MessageBO messageBO) {
        long time = messageBO.getDeliverTime();
        if (time > 0) {
            return time;
        }

        time = messageBO.getDelayTime();
        if (time > 0) {
            return System.currentTimeMillis() + time;
        }

        time = messageBO.getDelaySecond();
        if (time > 0) {
            return System.currentTimeMillis() + time * 1000;
        }

        log.error("message deliver time is invalid {}", messageBO);
        throw new InvalidRequestException(InvalidCode.ILLEGAL_DELIVERY_TIME, "message deliver time is invalid");
    }
}
