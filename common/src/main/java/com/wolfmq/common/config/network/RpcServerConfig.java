package com.wolfmq.common.config.network;

import java.io.Serializable;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RpcServerConfig implements Serializable {
    /**
     * Bind address may be hostname, IPv4 or IPv6.
     * By default, it's wildcard address, listening all network interfaces.
     */
    @Builder.Default
    private String address = "0.0.0.0";
    @Builder.Default
    private int port = 0;

    @Builder.Default
    private int bossThreadNum = 1;
    @Builder.Default
    private int workerThreadNum = 3;
    @Builder.Default
    private int businessThreadNum = 8;
    @Builder.Default
    private int callbackThreadNum = 0;

    @Builder.Default
    private boolean useEpoll = false;
    @Builder.Default
    private int onewaySemaphorePermits = 256;
    @Builder.Default
    private int asyncSemaphorePermits = 64;
    @Builder.Default
    private int maxChannelIdle = 120;

    @Builder.Default
    private int sendBufferSize = 0;
    @Builder.Default
    private int receiveBufferSize = 0;
    @Builder.Default
    private int writeBufferHighWater = 0;
    @Builder.Default
    private int writeBufferLowWater = 0;
    @Builder.Default
    private int socketBacklog = 1024;
    @Builder.Default
    private boolean enableNettyPool = true;

    @Builder.Default
    private boolean enableGracefullyShutdown = false;
    @Builder.Default
    private int shutdownWaitTime = 30_000;

}
