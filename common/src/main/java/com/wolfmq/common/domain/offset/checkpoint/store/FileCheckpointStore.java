package com.wolfmq.common.domain.offset.checkpoint.store;

import cn.coderule.common.util.io.FileUtil;
import cn.coderule.common.util.lang.StringUtil;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.domain.offset.checkpoint.CheckpointService;
import java.io.File;
import java.util.Map;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Data
public class FileCheckpointStore implements CheckpointService, CheckpointStore {
    private static final String CHECKPOINT_FILE = "checkpoint.json";

    private final StoreConfig storeConfig;
    private final String storePath;
    private MemoryCheckpointStore memoryStore;

    public FileCheckpointStore(StoreConfig storeConfig) {
        this.storeConfig = storeConfig;
        this.storePath = storeConfig.getPath().getCheckpointPath();

        this.memoryStore = new MemoryCheckpointStore(storeConfig);
    }

    @Override
    public void updateCommitOffset(int shardId, long commitOffset) {
        memoryStore.updateCommitOffset(shardId, commitOffset);
    }

    @Override
    public Long getCommitOffset(int shardId) {
        return memoryStore.getCommitOffset(shardId);
    }

    @Override
    public void updateDispatchedOffset(int shardId, long commitOffset) {
        memoryStore.updateDispatchedOffset(shardId, commitOffset);
    }

    @Override
    public Long getDispatchedOffset(int shardId) {
        return memoryStore.getDispatchedOffset(shardId);
    }

    @Override
    public void resetDispatchedOffset(int shardId, long commitOffset) {
        memoryStore.resetDispatchedOffset(shardId, commitOffset);
    }

    @Override
    public void updateMasterOffset(int shardId, long commitOffset) {
        memoryStore.updateMasterOffset(shardId, commitOffset);
    }

    @Override
    public Long getMasterOffset(int shardId) {
        return memoryStore.getMasterOffset(shardId);
    }

    @Override
    public String getQueueSnapshot(String topic, int queueId) {
        return memoryStore.getQueueSnapshot(topic, queueId);
    }

    @Override
    public void saveQueueSnapshot(String topic, int queueId, String snapshot) {
        memoryStore.saveQueueSnapshot(topic, queueId, snapshot);
    }

    @Override
    public String getIndexSnapshot() {
        return memoryStore.getIndexSnapshot();
    }

    @Override
    public void saveIndexSnapshot(String snapshot) {
        memoryStore.saveIndexSnapshot(snapshot);
    }

    @Override
    public long[] getMasterOffsets() {
        return memoryStore.getMasterOffsets();
    }

    @Override
    public long[] getCommitOffsets() {
        return memoryStore.getCommitOffsets();
    }

    @Override
    public long[] getDispatchedOffsets() {
        return memoryStore.getDispatchedOffsets();
    }

    @Override
    public Map<String, String> getQueueSnapshotMap() {
        return memoryStore.getQueueSnapshotMap();
    }

    @Override
    public void load() {
        String path = getCheckpointFilePath();
        if (StringUtil.isBlank(path)) {
            return;
        }

        if (!FileUtil.exists(path)) {
            return;
        }

        String data = FileUtil.readString(path);
        if (StringUtil.isBlank(data)) {
            return;
        }

        memoryStore.deserialize(data);
    }

    @Override
    public void save() {
        String path = getCheckpointFilePath();
        if (StringUtil.isBlank(path)) {
            log.warn("checkpoint store path is empty, skip saving");
            return;
        }

        String data = memoryStore.serialize();
        FileUtil.stringToFile(data, path);
    }

    private String getCheckpointFilePath() {
        if (StringUtil.isBlank(storePath)) {
            return null;
        }

        if (storePath.endsWith(".json")) {
            return storePath;
        }

        return storePath + File.separator + CHECKPOINT_FILE;
    }
}
