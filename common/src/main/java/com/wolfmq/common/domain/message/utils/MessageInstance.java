package com.wolfmq.common.domain.message.utils;

import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.domain.message.enums.MessageStatus;

public class MessageInstance {
    public static final MessageBO NOT_FOUND = MessageBO.builder()
        .status(MessageStatus.NO_MATCHED_MESSAGE)
        .build();

    public static final MessageBO INVALID_CRC = MessageBO.builder()
        .status(MessageStatus.INVALID_CRC)
        .build();

    public static final MessageBO BLANK_MESSAGE = MessageBO.builder()
        .status(MessageStatus.BLANK_MESSAGE)
        .build();

    public static MessageBO notFound() {
        return MessageInstance.NOT_FOUND;
    }

    public static MessageBO invalidCRC() {
        return MessageInstance.INVALID_CRC;
    }

    public static MessageBO blankMessage() {
        return MessageInstance.BLANK_MESSAGE;
    }
}
