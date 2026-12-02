package com.wolfmq.store.server.bootstrap;

import cn.coderule.common.convention.service.Lifecycle;
import cn.coderule.common.util.lang.string.StringUtil;
import cn.coderule.common.util.lang.collection.MapUtil;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.domain.meta.topic.constant.PermName;
import com.wolfmq.common.domain.meta.DataVersion;
import com.wolfmq.common.domain.meta.topic.Topic;
import com.wolfmq.common.domain.meta.topic.utils.TopicMap;
import com.wolfmq.common.domain.meta.service.TopicService;
import com.wolfmq.common.server.broker.RequestType;
import com.wolfmq.rpc.common.rpc.netty.NettyClient;
import com.wolfmq.rpc.registry.RegistryClient;
import com.wolfmq.rpc.registry.client.DefaultRegistryClient;
import com.wolfmq.rpc.registry.protocol.body.RegisterStoreResult;
import com.wolfmq.common.domain.meta.topic.dto.TopicConfigSerializeWrapper;
import com.wolfmq.common.server.registry.heartbeat.HeartBeat;
import com.wolfmq.common.server.registry.ServerInfo;
import com.wolfmq.common.server.registry.StoreInfo;
import com.wolfmq.common.server.registry.route.TopicInfo;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class StoreRegister implements Lifecycle {
    private static final long REGISTER_LOCK_TIMEOUT = 3000L;

    private final Supplier<TopicService> topicServiceSupplier;
    private final StoreConfig storeConfig;
    private final RegistryClient registryClient;
    private final Lock registerLock = new ReentrantLock();

    public StoreRegister(
        StoreConfig storeConfig,
        NettyClient nettyClient,
        Supplier<TopicService> topicServiceSupplier
    ) {
        this.topicServiceSupplier = topicServiceSupplier;
        this.registryClient = new DefaultRegistryClient(
            storeConfig.getRpcClient(),
            storeConfig.getRegistryAddress(),
            nettyClient
        );
        this.storeConfig = storeConfig;
    }

    @Override
    public void start() throws Exception {
        this.registryClient.start();

        // @todo: registerStore if needed
    }

    @Override
    public void shutdown() throws Exception {
        this.registryClient.shutdown();
    }

    public void registerTopic(Topic topic) {
        try {
            registerLock.lock();

            Topic registerTopic = mergeServerPermission(topic);
            TopicInfo topicInfo = createTopicInfo(registerTopic);

            registryClient.registerTopic(topicInfo);
        } finally {
            unlockRegister();
        }
    }

    public void registerStore(boolean updateOrderConfig, boolean oneway, boolean forceRegister) {
        if (!tryRegisterLock()) {
            return;
        }

        try {
            StoreInfo storeInfo = createStoreInfo(oneway, forceRegister);
            List<RegisterStoreResult> results = registryClient.registerStore(storeInfo);
            updateClusterInfo(results, updateOrderConfig);

            log.debug("register store, request: {}; response: {}", storeInfo, results);
        } finally {
            unlockRegister();
        }
    }

    public void unregisterStore() {
        if (!tryRegisterLock()) {
            log.error("unregister is proceeding, skip it.");
            return;
        }

        try {
            ServerInfo serverInfo = createServerInfo();
            registryClient.unregisterStore(serverInfo);
        } finally {
            unlockRegister();
        }
    }

    public void heartbeat() {
        if (!storeConfig.isEnableRegistryHeartbeat()) {
            return;
        }

        if (!tryRegisterLock()) {
            return;
        }

        try {
            HeartBeat heartBeat = createHeartBeat();
            registryClient.storeHeartbeat(heartBeat);
        } catch (Exception e) {
            log.error("store registry heartbeat error", e);
        } finally {
            unlockRegister();
        }
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private boolean tryRegisterLock() {
        try {
            return registerLock.tryLock(REGISTER_LOCK_TIMEOUT, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            log.warn("StoreRegister tryLock exception: ", e);
            return false;
        }
    }

    private void unlockRegister() {
        registerLock.unlock();
    }

    private ServerInfo createServerInfo() {
        return ServerInfo.builder()
            .clusterName(storeConfig.getCluster())
            .groupName(storeConfig.getGroup())
            .groupNo(storeConfig.getGroupNo())
            .address(storeConfig.getHost() + ":" + storeConfig.getPort())
            .build();
    }

    private TopicConfigSerializeWrapper getTopicInfo() {
        TopicService topicService = topicServiceSupplier.get();
        TopicMap topicMap = topicService.getTopicMap();

        TopicConfigSerializeWrapper topicInfo = new TopicConfigSerializeWrapper();
        topicInfo.setTopicConfigTable(topicMap.getTopicTable());
        topicInfo.setDataVersion(topicMap.getVersion());

        return topicInfo;
    }

    private StoreInfo createStoreInfo(boolean oneway, boolean forceRegister) {
        Integer storeIdleTimeout = storeConfig.isEnableReplicaPromotion()
            ? storeConfig.getStoreNotActiveTimeout()
            : null;

        return StoreInfo.builder()
            .clusterName(storeConfig.getCluster())
            .groupName(storeConfig.getGroup())
            .groupNo(storeConfig.getGroupNo())
            .address(storeConfig.getHost() + ":" + storeConfig.getPort())
            .haAddress(storeConfig.getHost() + ":" + storeConfig.getHaPort())

            .storeNotActiveTimeout(storeIdleTimeout)
            .registerTimeout(storeConfig.getRegisterTimeout())
            .heartbeatTimeout(storeConfig.getRegistryHeartbeatTimeout())
            .heartbeatInterval(storeConfig.getRegistryHeartbeatInterval())
            .enableReplicaPromotion(storeConfig.isEnableReplicaPromotion())
            .registerType(oneway ? RequestType.ONEWAY : RequestType.SYNC)
            .forceRegister(forceRegister)

            .topicInfo(getTopicInfo())
            .filterList(List.of())
            .build();
    }

    private void updateClusterInfo(List<RegisterStoreResult> results, boolean updateOrderConfig) {
        TopicService topicService = topicServiceSupplier.get();
        for (RegisterStoreResult result : results) {
            if (result == null) {
                continue;
            }

            if (shouldUpdateMasterAddress(result)) {
                storeConfig.setMasterAddress(result.getMasterAddr());
            }

            if (shouldUpdateHaAddress(result)) {
                storeConfig.setHaAddress(result.getHaServerAddr());
            }

            if (shouldUpdateOrderConfig(result, updateOrderConfig)) {
                topicService.updateOrderConfig(result.getKvTable().getTable());
            }
        }
    }

    private boolean shouldUpdateOrderConfig(RegisterStoreResult result, boolean updateOrderConfig) {
        return updateOrderConfig
            && null != result.getKvTable()
            && MapUtil.notEmpty(result.getKvTable().getTable());
    }

    private boolean shouldUpdateMasterAddress(RegisterStoreResult result) {
        return storeConfig.isRefreshMasterAddress()
            && StringUtil.notBlank(result.getMasterAddr())
            && !result.getMasterAddr().equals(storeConfig.getMasterAddress());
    }

    private boolean shouldUpdateHaAddress(RegisterStoreResult result) {
        return storeConfig.isRefreshHaAddress()
            && StringUtil.notBlank(result.getHaServerAddr())
            && !result.getHaServerAddr().equals(storeConfig.getHaAddress());
    }

    private HeartBeat createHeartBeat() {
        TopicService topicService = topicServiceSupplier.get();
        DataVersion version = topicService.getTopicMap().getVersion();

        return HeartBeat.builder()
            .clusterName(storeConfig.getCluster())
            .groupName(storeConfig.getGroup())
            .groupNo(storeConfig.getGroupNo())
            .address(storeConfig.getHost() + ":" + storeConfig.getPort())
            .heartbeatInterval(storeConfig.getRegistryHeartbeatInterval())
            .heartbeatTimeout(storeConfig.getRegistryHeartbeatTimeout())
            .inContainer(storeConfig.isInContainer())
            .version(version)
            .build();
    }

    private Topic mergeServerPermission(Topic topic) {
        Topic registerTopic = topic;
        if (!PermName.isWriteable(storeConfig.getPermission())
            || !PermName.isReadable(storeConfig.getPermission())) {
            registerTopic = new Topic(topic);
            registerTopic.setPerm(topic.getPerm() & storeConfig.getPermission());
        }

        return registerTopic;
    }

    private TopicInfo createTopicInfo(Topic registerTopic) {
        return TopicInfo.builder()
            .groupName(storeConfig.getGroup())
            .topic(registerTopic)
            .build();
    }

}
