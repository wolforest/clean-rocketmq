package com.wolfmq.common.server.store.checkpoint.store;

import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.domain.offset.checkpoint.store.FileCheckpointStore;
import com.wolfmq.common.testing.ConfigMock;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class FileCheckpointStoreTest {

    @Test
    void saveAndLoadShouldRestoreOffsets(@TempDir Path tempDir) {
        StoreConfig storeConfig = ConfigMock.createStoreConfig(tempDir.toString());
        FileCheckpointStore store = new FileCheckpointStore(storeConfig);
        store.updateCommitOffset(0, 100L);
        store.updateDispatchedOffset(1, 200L);
        store.updateDispatchedOffset(0, 500L);
        store.resetDispatchedOffset(0, 50L);
        store.updateMasterOffset(0, 300L);
        store.saveQueueSnapshot("topic", 0, "7,100,200");
        store.saveIndexSnapshot("index:1000,100,200");

        store.save();

        FileCheckpointStore loaded = new FileCheckpointStore(storeConfig);
        loaded.load();

        assertEquals(100L, loaded.getCommitOffset(0));
        assertEquals(0L, loaded.getCommitOffset(1));
        assertEquals(0L, loaded.getCommitOffsets()[1]);
        assertEquals(200L, loaded.getDispatchedOffset(1));
        assertEquals(50L, loaded.getDispatchedOffset(0));
        assertEquals(300L, loaded.getMasterOffset(0));
        assertNull(loaded.getQueueSnapshot("missing", 0));
        assertEquals("7,100,200", loaded.getQueueSnapshot("topic", 0));
        assertEquals("index:1000,100,200", loaded.getIndexSnapshot());

        // a repeated load must not keep snapshots from the previous run
        loaded.saveQueueSnapshot("stale", 0, "9");
        loaded.load();
        assertNull(loaded.getQueueSnapshot("stale", 0));
        assertEquals("7,100,200", loaded.getQueueSnapshot("topic", 0));
    }
}
