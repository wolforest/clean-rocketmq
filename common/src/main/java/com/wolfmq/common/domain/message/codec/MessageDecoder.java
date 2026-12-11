package com.wolfmq.common.domain.message.codec;

import cn.coderule.common.util.encrypt.HashUtil;
import cn.coderule.common.util.lang.string.StringUtil;
import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.domain.message.enums.MessageStatus;
import com.wolfmq.common.domain.message.enums.MessageVersion;
import com.wolfmq.common.domain.message.property.MessageConst;
import com.wolfmq.common.domain.message.property.MessageSysFlag;
import com.wolfmq.common.domain.message.utils.MessageInstance;
import com.wolfmq.common.domain.message.utils.MessageUtils;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class MessageDecoder {
    private static final int MIN_MESSAGE_LENGTH = 4;

    public static MessageBO decode(ByteBuffer byteBuffer) {
        return decode(byteBuffer, false);
    }

    public static MessageBO decode(ByteBuffer byteBuffer, boolean checkCRC) {
        int remaining = byteBuffer.remaining();
        if (remaining < MIN_MESSAGE_LENGTH) {
            log.error("Decode buffer too short: {}", remaining);
            return MessageInstance.notFound();
        }

        try {
            MessageBO msg = new MessageBO();

            // 1 TOTAL_SIZE
            int storeSize = byteBuffer.getInt();
            if (storeSize <= 0 || remaining < storeSize - MIN_MESSAGE_LENGTH) {
                log.error("Decode buffer too short: {}", storeSize);
                return MessageInstance.notFound();
            }

            // 2 MAGIC_CODE
            int magicCode = byteBuffer.getInt();
            msg.setMagicCode(magicCode);
            MessageVersion version;

            switch (magicCode) {
                case MessageConst.MESSAGE_MAGIC_CODE -> version = MessageVersion.V1;
                case MessageConst.MESSAGE_MAGIC_CODE_V2 -> version = MessageVersion.V2;
                case MessageConst.BLANK_MAGIC_CODE -> {
                    return MessageInstance.blankMessage();
                }
                default -> {
                    return MessageInstance.notFound();
                }
            }

            // 3 BODY_CRC
            int bodyCRC = byteBuffer.getInt();
            msg.setBodyCRC(bodyCRC);

            // 4 QUEUE_ID
            int queueId = byteBuffer.getInt();
            msg.setQueueId(queueId);

            // 5 FLAG
            int flag = byteBuffer.getInt();
            msg.setFlag(flag);

            // 6 QUEUE_OFFSET
            long queueOffset = byteBuffer.getLong();
            msg.setQueueOffset(queueOffset);

            // 7 COMMIT_OFFSET
            long commitOffset = byteBuffer.getLong();
            msg.setCommitOffset(commitOffset);

            // 8 SYSFLAG
            int sysFlag = byteBuffer.getInt();
            msg.setSysFlag(sysFlag);

            // 9 BORN_TIMESTAMP
            long bornTimeStamp = byteBuffer.getLong();
            msg.setBornTimestamp(bornTimeStamp);

            // 10 BORN_HOST
            int bornHostLength = MessageSysFlag.getBornHostLength(sysFlag) - 4;
            byte[] bornHost = new byte[bornHostLength];
            byteBuffer.get(bornHost, 0, bornHostLength);
            int port = byteBuffer.getInt();
            msg.setBornHost(new InetSocketAddress(InetAddress.getByAddress(bornHost), port));

            // 11 STORE_TIMESTAMP
            long storeTimestamp = byteBuffer.getLong();
            msg.setStoreTimestamp(storeTimestamp);

            // 12 STORE_HOST
            int storeHostLength = MessageSysFlag.getStoreHostLength(sysFlag) - 4;
            byte[] storeHost = new byte[storeHostLength];
            byteBuffer.get(storeHost, 0, storeHostLength);
            port = byteBuffer.getInt();
            msg.setStoreHost(new InetSocketAddress(InetAddress.getByAddress(storeHost), port));

            // 13 RECONSUME_TIMES
            int reconsumeTimes = byteBuffer.getInt();
            msg.setReconsumeTimes(reconsumeTimes);

            // 14 Prepared Transaction Offset
            long preparedTransactionOffset = byteBuffer.getLong();
            msg.setPrepareOffset(preparedTransactionOffset);

            // 15 BODY
            int bodyLen = byteBuffer.getInt();
            msg.setBodyLength(bodyLen);
            if (bodyLen > 0) {
                byte[] body = new byte[bodyLen];
                byteBuffer.get(body, 0, bodyLen);

                if (checkCRC) {
                    //crc body
                    int crc = HashUtil.crc32(body);
                    if (crc != bodyCRC) {
                        log.error("CRC check failed, body length: {}", bodyLen);
                        return MessageInstance.invalidCRC();
                    }
                }

                msg.setBody(body);
            }

            // 16 TOPIC
            int topicLen = version.getTopicLength(byteBuffer);
            byte[] topic = new byte[topicLen];
            byteBuffer.get(topic);
            msg.setTopic(new String(topic, StandardCharsets.UTF_8));
            msg.setTopicLength(topicLen);

            // 17 properties
            short propertiesLength = byteBuffer.getShort();
            msg.setPropertyLength(propertiesLength);
            if (propertiesLength > 0) {
                byte[] properties = new byte[propertiesLength];
                byteBuffer.get(properties);

                String propertiesString = new String(properties, StandardCharsets.UTF_8);
                Map<String, String> map = MessageUtils.stringToProperties(propertiesString);
                msg.setProperties(map);
            }

            int msgIDLength = storeHostLength + 4 + 8;
            ByteBuffer byteBufferMsgId = ByteBuffer.allocate(msgIDLength);
            String msgId = createMessageId(byteBufferMsgId, msg.getStoreHostBuffer(), msg.getCommitOffset());
            msg.setMessageId(msgId);

            int readLength = MessageEncoder.calculateMessageLength(msg);
            if (storeSize != readLength) {
                log.error("[BUG]Message size mismatch, messageLength: {}, readLength: {}, bodyLength: {}, topicLen: {}, propertiesLength: {}",
                    storeSize, readLength,  bodyLen, topicLen, propertiesLength);
                return MessageInstance.halfMessage(storeSize);
            }

            msg.setMessageLength(storeSize);
            msg.setStatus(MessageStatus.FOUND);
            return msg;
        } catch (Exception e) {
            byteBuffer.position(byteBuffer.limit());
        }

        return MessageInstance.notFound();
    }

    private static String createMessageId(final ByteBuffer buffer, final ByteBuffer addr, final long offset) {
        buffer.flip();
        int msgIDLength = addr.limit() == 8 ? 16 : 28;
        buffer.limit(msgIDLength);

        buffer.put(addr);
        buffer.putLong(offset);
        return StringUtil.bytes2string(buffer.array());
    }

}
