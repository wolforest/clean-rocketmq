package com.wolfmq.common.domain.message.enums;

import com.wolfmq.common.domain.message.property.MessageConst;
import java.nio.ByteBuffer;
import lombok.Getter;

@Getter
public enum MessageVersion {
    V1(MessageConst.MESSAGE_MAGIC_CODE_V1) {
        @Override
        public int getTopicLengthSize() {
            return 1;
        }

        @Override
        public int getTopicLength(ByteBuffer buffer) {
            return buffer.get();
        }

        @Override
        public int getTopicLength(ByteBuffer buffer, int index) {
            return buffer.get(index);
        }

        @Override
        public void putTopicLength(ByteBuffer buffer, int topicLength) {
            buffer.put((byte) topicLength);
        }
    },
    V2(MessageConst.MESSAGE_MAGIC_CODE_V2) {
        @Override
        public int getTopicLengthSize() {
            return 2;
        }

        @Override
        public int getTopicLength(ByteBuffer buffer) {
            return buffer.getShort();
        }

        @Override
        public int getTopicLength(ByteBuffer buffer, int index) {
            return buffer.getShort(index);
        }

        @Override
        public void putTopicLength(ByteBuffer buffer, int topicLength) {
            buffer.putShort((short) topicLength);
        }
    };

    private final int magicCode;

    MessageVersion(int magicCode) {
        this.magicCode = magicCode;
    }

    public static MessageVersion valueOfMagicCode(int magicCode) {
        switch (magicCode) {
            case MessageConst.MESSAGE_MAGIC_CODE -> {
                return MessageVersion.V1;
            }
            case MessageConst.MESSAGE_MAGIC_CODE_V2 ->  {
                return MessageVersion.V2;
            }
            default -> throw new IllegalArgumentException("Invalid magicCode " + magicCode);
        }
    }

    public abstract int getTopicLengthSize();
    public abstract int getTopicLength(ByteBuffer buffer);
    public abstract int getTopicLength(ByteBuffer buffer, int index);
    public abstract void putTopicLength(ByteBuffer buffer, int topicLength);
}
