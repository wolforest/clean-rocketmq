package com.wolfmq.common.domain.exchange;

import com.wolfmq.common.domain.message.MessageBO;

public interface Exchange {
    void route(MessageBO messageBO);
}
