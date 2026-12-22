package com.wolfmq.test.integration.broker.transaction;

import com.wolfmq.broker.api.TransactionController;
import com.wolfmq.broker.domain.transaction.Transaction;
import com.wolfmq.broker.domain.transaction.TransactionBootstrap;
import com.wolfmq.common.foundation.constant.ContextNamespace;
import com.wolfmq.test.integration.BrokerDomainHarness;
import com.wolfmq.test.integration.ContextSnapshots;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * TransactionBootstrap.initialize() registers exactly the Transaction in the
 * default namespace and the TransactionController in the API namespace.
 * (docs/project/design/broker-module-wiring-analysis.md §四 TransactionBootstrap).
 *
 * <p>the checker's thread pool is created here but starts no threads until
 * start(), which this test never runs.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TransactionBootstrapRegisterTest {

    @TempDir
    static Path tempDir;

    private static BrokerDomainHarness harness;
    private static ContextSnapshots before;
    private static ContextSnapshots after;

    @BeforeAll
    void initializeTransactionBootstrap() {
        harness = BrokerDomainHarness.create(tempDir);
        harness.initializeUpTo(TransactionBootstrap.class);
        before = harness.initializeTarget(TransactionBootstrap.class);
        after = harness.snapshot();
    }

    @Test
    void initialize_ShouldRegisterExactlyTheTransactionBeans() {
        assertEquals(
            Set.of(Transaction.class.getName()),
            after.addedKeys(ContextNamespace.APP, before)
        );
        assertEquals(
            Set.of(TransactionController.class.getName()),
            after.addedKeys(ContextNamespace.API, before)
        );
    }
}
