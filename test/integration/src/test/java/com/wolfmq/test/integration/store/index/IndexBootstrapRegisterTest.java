package com.wolfmq.test.integration.store.index;

import com.wolfmq.common.foundation.constant.ContextNamespace;
import com.wolfmq.store.domain.index.IndexBootstrap;
import com.wolfmq.store.domain.index.file.FileIndexService;
import com.wolfmq.test.integration.ContextSnapshots;
import com.wolfmq.test.integration.StoreDomainHarness;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * IndexBootstrap.initialize() registers exactly the FileIndexService in the
 * default namespace.
 * (docs/project/design/store-module-wiring-analysis.md §四 IndexBootstrap).
 *
 * <p>the IndexCommitHandler registration is between objects (CommitHandlerManager),
 * and the index files load in start(), which this test never runs.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class IndexBootstrapRegisterTest {

    @TempDir
    static Path tempDir;

    private static StoreDomainHarness harness;
    private static ContextSnapshots before;
    private static ContextSnapshots after;

    @BeforeAll
    void initializeIndexBootstrap() {
        harness = StoreDomainHarness.create(tempDir);
        harness.initializeUpTo(IndexBootstrap.class);
        before = harness.initializeTarget(IndexBootstrap.class);
        after = harness.snapshot();
    }

    @Test
    void initialize_ShouldRegisterExactlyTheIndexBeans() {
        assertEquals(
            Set.of(FileIndexService.class.getName()),
            after.addedKeys(ContextNamespace.APP, before)
        );
    }
}
