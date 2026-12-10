package com.wolfmq.common.domain.message.enums;

public enum MessageStatus {
    FOUND,

    UNKNOWN_ERROR,

    NO_MATCHED_MESSAGE,

    BLANK_MESSAGE,

    MESSAGE_WAS_REMOVING,

    OFFSET_FOUND_NULL,

    OFFSET_OVERFLOW_BADLY,

    OFFSET_OVERFLOW_ONE,

    OFFSET_TOO_SMALL,

    NO_MATCHED_LOGIC_QUEUE,

    NO_MESSAGE_IN_QUEUE,

    OFFSET_RESET,

    LOCK_FAILED,

    FLOW_CONTROL,
}
