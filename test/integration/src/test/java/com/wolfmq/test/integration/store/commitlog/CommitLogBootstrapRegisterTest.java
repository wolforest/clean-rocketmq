package com.wolfmq.test.integration.store.commitlog;

import cn.coderule.common.lang.exception.lang.ClassNotFoundException;
import com.wolfmq.common.foundation.constant.ContextNamespace;
import com.wolfmq.common.server.store.api.CommitLogStore;
import com.wolfmq.store.domain.commitlog.CommitLogBootstrap;
import com.wolfmq.store.domain.commitlog.CommitLogFacade;
import com.wolfmq.store.domain.commitlog.file.CommitLogManager;
import com.wolfmq.test.integration.ContextSnapshots;
import com.wolfmq.test.integration.StoreDomainHarness;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * CommitLogBootstrap.initialize() registers exactly:
 *  - CommitLogManager and CommitLogFacade in the default namespace
 *  - CommitLogStoreImpl under the CommitLogStore SPI key in the API namespace
 *    only - the default namespace has no CommitLogStore (the known MQStore /
 *    CommitLogStore asymmetry, store-module-wiring-analysis.md §六.1)
 * (docs/project/design/store-module-wiring-analysis.md §四 CommitLogBootstrap).
 *
 * <p>initialize() creates the shard directories and loads them (empty on a
 * fresh rootDir), but every flush thread starts in start(), which this test
 * never runs.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CommitLogBootstrapRegisterTest {

    @TempDir
    static Path tempDir;

    private static StoreDomainHarness harness;
    private static ContextSnapshots before;
    private static ContextSnapshots after;

    @BeforeAll
    void initializeCommitLogBootstrap() {
        harness = StoreDomainHarness.create(tempDir);
        harness.initializeUpTo(CommitLogBootstrap.class);
        before = harness.initializeTarget(CommitLogBootstrap.class);
        after = harness.snapshot();
    }

    @Test
    void initialize_ShouldRegisterExactlyTheCommitLogBeans() {
        assertEquals(
            Set.of(
                CommitLogManager.class.getName(),
                CommitLogFacade.class.getName()
            ),
            after.addedKeys(ContextNamespace.APP, before)
        );
        assertEquals(
            Set.of(CommitLogStore.class.getName()),
            after.addedKeys(ContextNamespace.API, before)
        );
    }

    @Test
    void commitLogStore_ShouldBeReachableFromTheApiNamespaceOnly() {
        assertThrows(ClassNotFoundException.class, () -> harness.context().getBean(CommitLogStore.class));
    }
}
