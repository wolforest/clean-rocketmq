package com.wolfmq.common.config.server;

import cn.coderule.common.lang.exception.server.IllegalConfigException;
import cn.coderule.common.util.lang.system.SystemUtil;
import cn.coderule.common.util.net.NetworkUtil;
import com.wolfmq.common.config.base.Common;
import com.wolfmq.common.config.base.ConfigAttribute;
import com.wolfmq.common.config.base.ServerIdentity;
import com.wolfmq.common.config.business.MessageConfig;
import com.wolfmq.common.config.business.TimerConfig;
import com.wolfmq.common.config.business.TopicConfig;
import com.wolfmq.common.config.network.RpcClientConfig;
import com.wolfmq.common.config.network.RpcServerConfig;
import com.wolfmq.common.config.store.CheckpointConfig;
import com.wolfmq.common.config.store.CommitConfig;
import com.wolfmq.common.config.store.ConsumeQueueConfig;
import com.wolfmq.common.config.store.IndexConfig;
import com.wolfmq.common.config.store.MetaConfig;
import com.wolfmq.common.config.store.RetentionConfig;
import com.wolfmq.common.config.store.StorePath;
import com.wolfmq.common.domain.meta.topic.constant.PermName;
import java.io.File;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class StoreConfig extends ServerIdentity {
    private String host = NetworkUtil.getLocalAddress();
    private int port = ConfigAttribute.STORE_PORT;

    private String rootDir = System.getProperty("user.home") + File.separator + "mq";
    private transient StorePath path = new StorePath(rootDir);
    /**
     *
     */
    private long serverReadyTime = 0L;

    /**
     * broker permission
     * default: Readable and writable
     */
    private int permission = PermName.PERM_READ | PermName.PERM_WRITE;


    private boolean enableStoreRegister = true;
    private String registryAddress = "127.0.0.1:9876";

    private boolean fetchRegistryAddressByDns = false;
    private boolean fetchRegistryAddressByHttp = false;
    private boolean enableRegistryHeartbeat = true;
    private int fetchRegistryAddressInterval = 60 * 1000;

    // register request timeout
    private int registerTimeout = 24_000;
    // should > 10_000 && < 60_000
    private int registerInterval = 30_000;
    /**
     * How long the broker will be considered as inactive by nameserver since last heartbeat.
     * Effective only if enableReplicaPromotion(enableSlaveActingMaster) is true
     * RocketMQ name: brokerNotActiveTimeoutMillis
     *
     * <p> send to registry while registering:
     *   - StoreInfo.storeNotActiveTimeout (if enableReplicaPromotion)
     *   - RegisterBrokerRequestHeader.heartbeatTimeoutMillis (if not null)
     *   - Registry server:
     *      - if null, StoreRegistry.DEFAULT_STORE_NOT_ACTIVE_TIMEOUT
     */
    private int storeNotActiveTimeout = 10_000;

    private int registryHeartbeatInterval = 1_000;
    private int registryHeartbeatTimeout = 1_000;

    private int bossThreadNum = 1;
    private int workerThreadNum = 3;
    private int businessThreadNum = 8;
    private int callbackThreadNum = 0;

    private int enqueueThreadNum = Math.min(4, SystemUtil.getProcessorNumber());
    private int enqueueQueueCapacity = 10000;
    private int pullThreadNum = SystemUtil.getProcessorNumber() * 2;
    private int pullQueueCapacity = 10000;
    private int adminThreadNum = Math.min(4, SystemUtil.getProcessorNumber());
    private int adminQueueCapacity = 10000;

    private int syncFlushTimeout = 5 * 1000;

    private int schedulerPoolSize = 1;
    private int schedulerShutdownTimeout = 3;

    /**
     * not supported yet: nothing ever writes into the pool buffers, so enabling it would have
     * the committer copy the never-filled writeCache over the commitLog and zero the data.
     * {@code ComponentRegister} refuses a store configured with it.
     */
    private boolean enableTransientPool = false;
    private int transientPoolSize = 5;
    private int transientFileSize = 100 * 1024 * 1024;
    private boolean fastFailIfNotExistInTransientPool = true;

    private long stateMachineVersion = 0;

    private boolean enableHA = false;
    /**
     * write is answered only after a slave acknowledged it
     * (RocketMQ name: BrokerRole.SYNC_MASTER).
     * Without it the commitLog is replicated in the background.
     * A write waits at most slaveTimeout.
     */
    private boolean syncReplication = false;
    private String masterAddress;
    /**
     * Slave will act master when failover.
     * For example, if master down, timer or transaction message
     * which is expired in slave will put to master.
     * master of the same process in broker container mode
     * or other masters in cluster when enableFailoverRemotingActing is true.
     * when enableReplicaPromotion is true.
     * RocketMQ name: enableSlaveActingMaster
     */
    private boolean enableReplicaPromotion = false;

    private boolean refreshMasterAddress = false;
    private boolean refreshHaAddress = false;

    private String haAddress;
    private int haPort = ConfigAttribute.HA_PORT;
    private int haHeartbeatInterval = 5_000;
    private int haHouseKeepingInterval = 20_000;
    private int slaveTimeout = 3_000;

    private boolean enableHaFlowControl = false;
    private long maxHaTransferBytesPerSecond = 100 * 1024 * 1024;
    private int maxSlaveGap = 256 * 1024 * 1024;
    private long maxSlaveDelayTime = 15_000;
    private int maxHaTransferSize = 32 * 1024;

    /**
     * performance related property
     * if true:
     *    will lock the consume queue while insert message.
     * if false:
     *    will assign the consume queue offset asynchronously.
     *    and improve performance
     */
    private boolean enablePreAssignOffset = ConfigAttribute.ENABLE_PRE_ASSIGN_QUEUE_OFFSET;

    private Common common;
    private RetentionConfig retention = new RetentionConfig();
    private CheckpointConfig checkpoint = new CheckpointConfig();
    private MessageConfig message = new MessageConfig();
    private TopicConfig topic = new TopicConfig();

    private CommitConfig commit = new CommitConfig();
    private ConsumeQueueConfig consumeQueue = new ConsumeQueueConfig();
    private IndexConfig index = new IndexConfig();
    private TimerConfig timer = new TimerConfig();
    private MetaConfig meta = new MetaConfig();

    private RpcClientConfig rpcClient = new RpcClientConfig();
    private RpcServerConfig rpcServer = new RpcServerConfig();

    public SocketAddress getHostAddress() {
        return new InetSocketAddress(host, port);
    }

    public void setRootDir(String rootDir) {
        this.rootDir = rootDir;
        // StorePath.createDirectories() only runs in its constructor
        // recreate for test env which changes rootDir
        this.path = new StorePath(rootDir);
    }

    public int getHaPort() {
        if (haPort <= 0) {
            throw new IllegalConfigException("HA port must be greater than 0");
        }

        return haPort;
    }
}
