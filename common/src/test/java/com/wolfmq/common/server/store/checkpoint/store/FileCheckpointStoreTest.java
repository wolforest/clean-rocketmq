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
        store.updateMasterOffset(0, 300L);
        store.saveIndexSnapshot("index:1000,100,200");

        store.save();

        FileCheckpointStore loaded = new FileCheckpointStore(storeConfig);
        loaded.load();

        assertEquals(100L, loaded.getCommitOffset(0));
        assertEquals(200L, loaded.getDispatchedOffset(1));
        assertEquals(300L, loaded.getMasterOffset(0));
        assertEquals("index:1000,100,200", loaded.getIndexSnapshot());
    }
}
