package com.wolfmq.common.domain.message.codec;

import cn.coderule.common.lang.type.Pair;
import cn.coderule.common.util.lang.text.StringUtil;
import com.wolfmq.common.config.business.MessageConfig;
import com.wolfmq.common.domain.message.property.MessageSysFlag;
import com.wolfmq.common.foundation.constant.MQConstants;
import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.domain.message.enums.MessageVersion;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufAllocator;
import io.netty.buffer.UnpooledByteBufAllocator;
import java.nio.ByteBuffer;
import java.util.HashSet;
import java.util.Set;

public class MessageEncoder {
    private final ByteBuf buffer;
    private final int propertyCRCLength;

    public MessageEncoder(MessageConfig messageConfig) {
        ByteBufAllocator allocator = UnpooledByteBufAllocator.DEFAULT;
        buffer = allocator.directBuffer(messageConfig.getMaxMessageSize());

        this.propertyCRCLength = messageConfig.isEnablePropertyCRC()
            ? messageConfig.getPropertyCRCLength()
            : 0;
    }

    public static Pair<Boolean, Set<String>> validate(MessageBO messageBO) {
        boolean status = true;
        Set<String> errorKeys = new HashSet<>();

        if (messageBO.getQueueId() < 0) {
            status = false;
            errorKeys.add("queueId");
        }

        if (messageBO.getFlag() < 0) {
            status = false;
            errorKeys.add("flag");
        }

        if (messageBO.getQueueOffset() < 0) {
            status = false;
            errorKeys.add("queueOffset");
        }

        if (messageBO.getCommitOffset() < 0) {
            status = false;
            errorKeys.add("commitOffset");
        }

        if (messageBO.getSysFlag() < 0) {
            status = false;
            errorKeys.add("sysFlag");
        }

        if (messageBO.getBornTimestamp() < 0) {
            status = false;
            errorKeys.add("bornTimestamp");
        }

        if (messageBO.getStoreTimestamp() < 0) {
            status = false;
            errorKeys.add("storeTimestamp");
        }

        if (null == messageBO.getBornHostBytes()) {
            status = false;
            errorKeys.add("bornHost");
        }

        if (null == messageBO.getStoreHostBytes()) {
            status = false;
            errorKeys.add("storeHost");
        }

        if (messageBO.getReconsumeTimes() < 0) {
            status = false;
            errorKeys.add("reconsumeTimes");
        }

        if (messageBO.getPrepareOffset() < 0) {
            status = false;
            errorKeys.add("preparedTransactionOffset");
        }

        if (StringUtil.isBlank(messageBO.getTopic())) {
            status = false;
            errorKeys.add("topic");
        }

        if (null == messageBO.getBody()) {
            status = false;
            errorKeys.add("body");
        }

        return Pair.of(status, errorKeys);
    }

    public static int calculateMessageLength(MessageBO messageBO) {
        int messageLength = calculateMessageLength(
            messageBO.getVersion(),
            messageBO.getSysFlag(),
            messageBO.getTopicLength(),
            messageBO.getBodyLength(),
            messageBO.getPropertiesBytes().length
        );
        messageBO.setMessageLength(messageLength);
        return messageLength;
    }

    public static void calculateMessageLength(MessageBO messageBO, int propertiesLength) {
        int messageLength = calculateMessageLength(
            messageBO.getVersion(),
            messageBO.getSysFlag(),
            messageBO.getTopicLength(),
            messageBO.getBodyLength(),
            propertiesLength
        );
        messageBO.setMessageLength(messageLength);
    }

    public static int calculateMessageLength(MessageVersion messageVersion,
        int sysFlag, int topicLength, int bodyLength, int propertiesLength) {

        int bornHostLength = MessageSysFlag.getBornHostLength(sysFlag);
        int storeHostLength = MessageSysFlag.getStoreHostLength(sysFlag);

        return 4 //TOTAL_SIZE
            + 4 //MAGIC_CODE
            + 4 //BODY_CRC
            + 4 //QUEUE_ID
            + 4 //FLAG
            + 8 //QUEUE_OFFSET
            + 8 //COMMITLOG_OFFSET
            + 4 //SYSFLAG
            + 8 //BORN_TIMESTAMP
            + bornHostLength //BORN_HOST
            + 8 //STORE_TIMESTAMP
            + storeHostLength //STORE_HOST_ADDRESS
            + 4 //RECONSUME_TIMES
            + 8 //Prepared Transaction Offset
            + 4 + bodyLength //BODY
            + messageVersion.getTopicLengthSize() + topicLength //TOPIC
            + 2 + propertiesLength; //propertiesLength
    }

    public ByteBuffer encode(MessageBO messageBO) {
        return encode(messageBO,  null);
    }

    public ByteBuffer encode(MessageBO messageBO, byte[] propertyBytes) {
        buffer.clear();

        if (null == propertyBytes) {
            propertyBytes = messageBO.getPropertiesBytes();
        }

        if (messageBO.getMessageLength() < 0) {
            calculateMessageLength(messageBO, propertyBytes.length);
        }

        // 1 TOTAL_SIZE
        buffer.writeInt(messageBO.getMessageLength());
        // 2 MAGIC_CODE
        buffer.writeInt(messageBO.getVersion().getMagicCode());
        // 3 BODY_CRC
        buffer.writeInt(messageBO.getBodyCRC());
        // 4 QUEUE_ID
        buffer.writeInt(messageBO.getQueueId());
        // 5 FLAG
        buffer.writeInt(messageBO.getFlag());
        // 6 QUEUE_OFFSET
        buffer.writeLong(messageBO.getQueueOffset());
        // 7 COMMIT_OFFSET
        buffer.writeLong(messageBO.getCommitOffset());
        // 8 SYSFLAG
        buffer.writeInt(messageBO.getSysFlag());
        // 9 BORN_TIMESTAMP
        buffer.writeLong(messageBO.getBornTimestamp());
        // 10 BORN_HOST
        buffer.writeBytes(messageBO.getBornHostBytes());
        // 11 STORE_TIMESTAMP
        buffer.writeLong(messageBO.getStoreTimestamp());
        // 12 STORE_HOST
        buffer.writeBytes(messageBO.getStoreHostBytes());
        // 13 RECONSUME_TIMES
        buffer.writeInt(messageBO.getReconsumeTimes());
        // 14 Prepared Transaction Offset
        buffer.writeLong(messageBO.getPrepareOffset());
        // 15 BODY
        writeBody(messageBO);
        // 16 TOPIC
        writeTopic(messageBO);
        // 17 PROPERTIES
        writeProperty(propertyBytes);
        // 18 CRC
        buffer.writerIndex(buffer.writerIndex() + propertyCRCLength);

        return buffer.nioBuffer(0, messageBO.getMessageLength());
    }

    private void writeBody(MessageBO messageBO) {
        buffer.writeInt(messageBO.getBodyLength());
        if (messageBO.getBodyLength() > 0) {
            buffer.writeBytes(messageBO.getBody());
        }
    }

    private void writeTopic(MessageBO messageBO) {
        if (MessageVersion.V2.equals(messageBO.getVersion())) {
            buffer.writeShort((short) messageBO.getTopicLength());
        } else {
            buffer.writeByte((byte) messageBO.getTopicLength());
        }

        buffer.writeBytes(
            messageBO.getTopic().getBytes(MQConstants.MQ_CHARSET)
        );
    }

    private void writeProperty(byte[] propertyBytes) {
        buffer.writeShort((short) propertyBytes.length);
        buffer.writeBytes(propertyBytes);
    }

}
