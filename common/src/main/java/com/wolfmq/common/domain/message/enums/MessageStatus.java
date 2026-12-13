package com.wolfmq.common.domain.message.enums;

public enum MessageStatus {
    FOUND,

    UNKNOWN_ERROR,

    // part of message was flushed
    // it means message was flushing
    // or server was shutdown abnormally
    HALF_MESSAGE,

    NO_MATCHED_MESSAGE,

    INVALID_CRC,

    BLANK_MESSAGE,

    END_OF_FILE,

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
