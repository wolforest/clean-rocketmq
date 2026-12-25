package com.wolfmq.common.config.server;

import cn.coderule.common.util.lang.system.SystemUtil;
import cn.coderule.common.util.lang.text.StringUtil;
import cn.coderule.common.util.net.NetworkUtil;
import com.wolfmq.common.config.base.Common;
import com.wolfmq.common.config.base.ConfigAttribute;
import com.wolfmq.common.config.base.ServerIdentity;
import com.wolfmq.common.config.business.MessageConfig;
import com.wolfmq.common.config.business.TaskConfig;
import com.wolfmq.common.config.business.TimerConfig;
import com.wolfmq.common.config.business.TopicConfig;
import com.wolfmq.common.config.business.TransactionConfig;
import com.wolfmq.common.config.network.GrpcConfig;
import com.wolfmq.common.config.network.RpcClientConfig;
import com.wolfmq.common.config.network.RpcServerConfig;
import com.wolfmq.common.server.registry.RegistryUtils;
import java.io.File;
import java.io.Serializable;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.extern.slf4j.Slf4j;

@Data
@Slf4j
@EqualsAndHashCode(callSuper = true)
public class BrokerConfig extends ServerIdentity implements Serializable {
    private String host = NetworkUtil.getLocalAddress();
    private Integer port = ConfigAttribute.GRPC_PORT;

    private String rootDir = System.getProperty("user.home") + File.separator + "mq";

    private boolean enableGrpc = true;
    private boolean enableRpc = false;
    private boolean enableAmqp10 = false;
    private boolean enableAmqp091 = false;

    private boolean enableTrace = false;
    private boolean enableEmbedStore = true;
    private boolean enableRemoteStore = false;

    private long channelExpireTime = 120_000;
    private long subscriptionExpireTime = 600_000;
    private int maxChannelFetchTimes = 3;
    private int maxChannelRetryTimes = 3;

    private int scanIdleChannelsInterval = 10_000;
    private int scanIdleChannelsDelay = 10_000;

    private int producerThreadNum = SystemUtil.getProcessorNumber();
    private int producerQueueCapacity = 10000;
    private int consumerThreadNum = SystemUtil.getProcessorNumber();
    private int consumerQueueCapacity = 10000;

    private boolean enableBrokerRegister = false;
    private String registryAddress = "127.0.0.1:9876";
    private boolean fetchRegistryAddressByDns = false;
    private boolean fetchRegistryAddressByHttp = false;
    private boolean enableRegistryHeartbeat = false;

    private int fetchRegistryAddressInterval = 60 * 1000;
    private int registryTimeout = 24_000;
    private int registryHeartbeatInterval = 1_000;
    private int registryHeartbeatTimeout = 1_000;

    private int syncRouteTimeout = 3_000;
    private int syncRouteInterval = 30_000;

    private long serverReadyTime = 0L;

    private Common common;
    private MessageConfig message = new MessageConfig();
    private TopicConfig topic = new TopicConfig();
    private TimerConfig timer = new TimerConfig();
    private TransactionConfig transaction = new TransactionConfig();
    private TaskConfig task = new TaskConfig();

    private GrpcConfig grpc = new GrpcConfig();
    private RpcClientConfig rpcClient = new RpcClientConfig();
    private RpcServerConfig rpcServer = new RpcServerConfig();

    public SocketAddress getHostAddress() {
        return new InetSocketAddress(host, port);
    }

    public boolean isEnableRegister() {
        if (!enableBrokerRegister) {
            return false;
        }

        if (StringUtil.notBlank(registryAddress)) {
            return true;
        }

        log.error("registryAddress for broker can't be blank");
        return false;
    }
}
