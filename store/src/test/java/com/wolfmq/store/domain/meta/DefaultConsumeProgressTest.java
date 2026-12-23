package com.wolfmq.store.domain.meta;

import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.testing.ConfigMock;
import com.wolfmq.common.domain.offset.consumer.DefaultConsumeProgress;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class DefaultConsumeProgressTest {

    @TempDir
    Path tempDir;

    @Test
    void load_WhenFileMissing_ShouldInitializeAndSupportPutGet() {
        StoreConfig storeConfig = ConfigMock.createStoreConfig(tempDir.toString());
        String storePath = tempDir.resolve("consume-offset.json").toString();
        DefaultConsumeProgress service = new DefaultConsumeProgress(storeConfig, storePath);

        service.load();
        service.putOffset("g1", "t1", 0, 123L);

        assertEquals(123L, service.getOffset("g1", "t1", 0));
        assertTrue(service.findTopicByGroup("g1").contains("t1"));
        assertTrue(service.findGroupByTopic("t1").contains("g1"));
    }

    @Test
    void storeAndLoad_ShouldPersistOffsets() {
        StoreConfig storeConfig = ConfigMock.createStoreConfig(tempDir.toString());
        String storePath = tempDir.resolve("consume-offset.json").toString();

        DefaultConsumeProgress service = new DefaultConsumeProgress(storeConfig, storePath);
        service.load();
        service.putOffset("g1", "t1", 1, 456L);
        service.store();

        DefaultConsumeProgress reloaded = new DefaultConsumeProgress(storeConfig, storePath);
        reloaded.load();

        assertEquals(456L, reloaded.getOffset("g1", "t1", 1));

        reloaded.deleteByTopic("t1");
        assertEquals(-1L, reloaded.getOffset("g1", "t1", 1));
    }
}

