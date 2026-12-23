package com.wolfmq.common.server.broker;

import com.wolfmq.common.foundation.constant.code.LanguageCode;
import io.netty.channel.Channel;
import java.io.Serializable;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ClientChannelInfo implements Serializable {
    private Channel channel;
    private String clientId;
    private LanguageCode language;
    private int version;
    @Builder.Default
    private volatile long lastUpdateTime = System.currentTimeMillis();

    public ClientChannelInfo(Channel channel) {
        this(channel, null, null, 0);
    }

    public ClientChannelInfo(Channel channel, String clientId, LanguageCode language, int version) {
        this.channel = channel;
        this.clientId = clientId;
        this.language = language;
        this.version = version;
        this.lastUpdateTime = System.currentTimeMillis();
    }
}
