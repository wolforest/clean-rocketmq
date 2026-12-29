package com.wolfmq.store.server.ha.support;

import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.config.store.CommitConfig;
import com.wolfmq.common.domain.commitlog.CommitLog;
import com.wolfmq.common.domain.commitlog.flush.FlushType;
import com.wolfmq.common.domain.offset.QueueProgress;
import com.wolfmq.common.foundation.lock.server.ShutdownLock;
import com.wolfmq.common.server.store.api.CommitLogStore;
import com.wolfmq.common.testing.ConfigMock;
import com.wolfmq.store.api.CommitLogStoreImpl;
import com.wolfmq.store.domain.commitlog.CommitLogFacade;
import com.wolfmq.store.domain.commitlog.file.CommitLogFactory;
import com.wolfmq.store.domain.commitlog.file.CommitLogManager;
import com.wolfmq.store.domain.commitlog.file.FileCommitLog;
import com.wolfmq.store.domain.offset.DefaultQueueProgress;
import com.wolfmq.store.domain.offset.checkpoint.store.CheckpointStore;
import com.wolfmq.store.domain.offset.checkpoint.store.FileCheckpointStore;
import com.wolfmq.store.domain.offset.commitlog.OffsetCodec;
import com.wolfmq.store.domain.offset.consumequeue.QueueOffsetManager;
import com.wolfmq.store.domain.offset.index.IndexOffsetManager;
import com.wolfmq.store.infra.file.AllocateMappedFileService;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import lombok.Getter;

/**
 * One storage node (master or slave) backed by the real commitLog stack:
 * real CommitLogManager / FileCommitLog / DefaultMappedFileQueue / AllocateMappedFileService.
 * Mirrors the wiring of BaseCommitLogIntegrationTest in the commitlog package.
 */
public final class StorageNode implements AutoCloseable {

    public static final int FILE_SIZE = 1024 * 1024;

    @Getter
    private final String name;
    @Getter
    private final Path root;
    @Getter
    private final StoreConfig storeConfig;
    @Getter
    private final QueueProgress queueProgress;
    @Getter
    private final CommitLogManager logManager;
    @Getter
    private final CommitLogFacade facade;
    @Getter
    private final CommitLogStore commitLogStore;
    @Getter
    private final OffsetCodec codec;
    @Getter
    private final int shardCount;

    private final AllocateMappedFileService allocateService;
    private final FileCheckpointStore checkpointStore;
    private final ShutdownLock shutdownLock;
    private boolean flushed;
    private boolean deleted;

    private StorageNode(
        String name,
        Path root,
        StoreConfig storeConfig,
        QueueProgress queueProgress,
        FileCheckpointStore checkpointStore,
        ShutdownLock shutdownLock,
        CommitLogManager logManager,
        AllocateMappedFileService allocateService
    ) {
        this.name = name;
        this.root = root;
        this.storeConfig = storeConfig;
        this.queueProgress = queueProgress;
        this.checkpointStore = checkpointStore;
        this.shutdownLock = shutdownLock;
        this.logManager = logManager;
        this.allocateService = allocateService;
        this.facade = new CommitLogFacade(logManager);
        this.commitLogStore = new CommitLogStoreImpl(facade);
        this.codec = logManager.getOffsetCodec();
        this.shardCount = storeConfig.getCommit().getShardingNumber();
    }

    public static StorageNode create(Path parent, String name, int shardCount, int maxShardingNumber)
        throws Exception {
        return create(parent, name, shardCount, maxShardingNumber, FlushType.ASYNC);
    }

    /**
     * boot a node on the files under parent/name, the way the store boots:
     * the checkpoint is loaded first and tells whether the last stop was clean, the commitLog
     * recovers on top of it. A node booted again on the same directory is a restart.
     */
    public static StorageNode create(
        Path parent,
        String name,
        int shardCount,
        int maxShardingNumber,
        FlushType flushType
    ) throws Exception {
        Path root = parent.resolve(name);
        StoreConfig storeConfig = ConfigMock.createStoreConfig(root.toString());

        CommitConfig commitConfig = storeConfig.getCommit();
        commitConfig.setFileSize(FILE_SIZE);
        commitConfig.setShardingNumber(shardCount);
        commitConfig.setMaxShardingNumber(maxShardingNumber);
        // HA semantics don't flush locally: async keeps the tests fast, everything is flushed
        // when the node is stopped
        commitConfig.setFlushType(flushType);

        // what Store.initialize() does: the abort file tells whether the last run stopped cleanly
        ShutdownLock shutdownLock = new ShutdownLock(storeConfig.getPath().getAbortFile());

        // what CheckpointManager.initialize() does, before the commitLog recovers
        FileCheckpointStore checkpointStore = new FileCheckpointStore(storeConfig);
        checkpointStore.load();
        QueueProgress queueProgress = createQueueProgress(storeConfig, checkpointStore);
        queueProgress.setShutdownSuccessfully(!shutdownLock.isLocked());

        AllocateMappedFileService allocateService = new AllocateMappedFileService(storeConfig);
        allocateService.start();

        CommitLogFactory factory = new CommitLogFactory(storeConfig, queueProgress, allocateService);
        CommitLogManager logManager = new CommitLogManager(commitConfig, factory);
        logManager.initialize();
        logManager.start();

        // what Store.start() does: from here on the next startup knows this run didn't stop cleanly
        // unless the node is stopped
        shutdownLock.lock();

        return new StorageNode(name, root, storeConfig, queueProgress, checkpointStore, shutdownLock,
            logManager, allocateService);
    }

    private static QueueProgress createQueueProgress(StoreConfig storeConfig, CheckpointStore checkpointStore) {
        int shardCount = storeConfig.getCommit().getShardingNumber();

        return new DefaultQueueProgress(
            checkpointStore,
            new OffsetCodec(storeConfig.getCommit().getMaxShardingNumber()),
            new QueueOffsetManager(checkpointStore, shardCount),
            new IndexOffsetManager(checkpointStore, shardCount)
        );
    }

    public FileCommitLog shard(int shardId) {
        return (FileCommitLog) logManager.selectByShard(shardId);
    }

    public Path shardDir(int shardId) {
        return root.resolve(storeConfig.getCommit().getDirName()).resolve(String.valueOf(shardId));
    }

    /**
     * files of the shard the commitLog holds in memory (a file that was only pre-allocated
     * by the AllocateMappedFileService is not in the queue yet)
     */
    public int shardFileCount(int shardId) {
        return shard(shardId).getMappedFileQueue().size();
    }

    /**
     * stop the node the way the store stops: the flushers write their last checkpoint, the
     * checkpoint is saved, the node is marked as cleanly stopped. Data files stay on disk so
     * that two nodes can be compared, or the node can be restarted.
     */
    public void flushAndStopServices() throws Exception {
        if (flushed) {
            return;
        }
        flushed = true;
        logManager.shutdown();
        allocateService.shutdown();
        // what CheckpointManager.shutdown() and Store.shutdown() do: the checkpoint is saved,
        // then the abort file goes away, so the next startup trusts the checkpoint
        checkpointStore.save();
        shutdownLock.unlock();
    }

    /**
     * the node goes down without stopping anything: the way a crash or a kill -9 leaves it.
     * The next startup finds the abort file and recovers by scanning.
     */
    public void crash() throws Exception {
        flushed = true;
        // nothing is flushed or saved on purpose, the mapped files are only released
        for (int shardId = 0; shardId < shardCount; shardId++) {
            shard(shardId).getMappedFileQueue().shutdown(0);
        }
        allocateService.shutdown();
    }

    /**
     * stop the services and delete the commitLog files of the node
     */
    @Override
    public void close() throws Exception {
        flushAndStopServices();
        if (deleted) {
            return;
        }
        deleted = true;
        for (int shardId = 0; shardId < shardCount; shardId++) {
            CommitLog commitLog = logManager.selectByShard(shardId);
            if (commitLog != null) {
                commitLog.destroy();
            }
        }
    }

    public static List<String> listFileNames(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return new ArrayList<>();
        }
        try (var stream = Files.list(dir)) {
            List<String> names = new ArrayList<>();
            stream.map(p -> p.getFileName().toString()).sorted().forEach(names::add);
            return names;
        }
    }

    /**
     * the strongest consistency check: every file of the shard must exist on both nodes
     * with identical content, including the end-of-file markers and the zeros behind them.
     */
    public static void assertShardFilesIdentical(StorageNode master, StorageNode slave, int shardId)
        throws IOException {
        List<String> masterFiles = listFileNames(master.shardDir(shardId));
        List<String> slaveFiles = listFileNames(slave.shardDir(shardId));

        if (!masterFiles.equals(slaveFiles)) {
            throw new AssertionError("shard " + shardId + " file names differ, master=" + masterFiles
                + ", slave=" + slaveFiles);
        }

        for (String fileName : masterFiles) {
            byte[] masterBytes = Files.readAllBytes(master.shardDir(shardId).resolve(fileName));
            byte[] slaveBytes = Files.readAllBytes(slave.shardDir(shardId).resolve(fileName));
            if (!Arrays.equals(masterBytes, slaveBytes)) {
                int firstDiff = firstDifference(masterBytes, slaveBytes);
                throw new AssertionError("shard " + shardId + " file " + fileName + " differs at byte "
                    + firstDiff + ", master size=" + masterBytes.length + ", slave size=" + slaveBytes.length);
            }
        }
    }

    public static void assertAllShardsIdentical(StorageNode master, StorageNode slave) throws IOException {
        for (int shardId = 0; shardId < master.getShardCount(); shardId++) {
            assertShardFilesIdentical(master, slave, shardId);
        }
    }

    private static int firstDifference(byte[] a, byte[] b) {
        int limit = Math.min(a.length, b.length);
        for (int i = 0; i < limit; i++) {
            if (a[i] != b[i]) {
                return i;
            }
        }
        return limit;
    }
}
