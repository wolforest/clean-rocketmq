package com.wolfmq.test.integration.broker.route;

import com.wolfmq.broker.api.RouteController;
import com.wolfmq.broker.domain.route.RouteBootstrap;
import com.wolfmq.broker.domain.route.RouteService;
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
 * RouteBootstrap (formerly MetaBootstrap) .initialize() registers exactly the
 * RouteService in the default namespace and the RouteController in the API
 * namespace.
 * (docs/project/design/broker-module-wiring-analysis.md §四 MetaBootstrap, renamed
 * to RouteBootstrap with the meta -> route sub domain on 2026-12-18).
 *
 * <p>with the registry address non-blank it wires a RouteLoader into the
 * RouteService; nothing connects to the registry during initialize().
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RouteBootstrapRegisterTest {

    @TempDir
    static Path tempDir;

    private static BrokerDomainHarness harness;
    private static ContextSnapshots before;
    private static ContextSnapshots after;

    @BeforeAll
    void initializeRouteBootstrap() {
        harness = BrokerDomainHarness.create(tempDir);
        harness.initializeUpTo(RouteBootstrap.class);
        before = harness.initializeTarget(RouteBootstrap.class);
        after = harness.snapshot();
    }

    @Test
    void initialize_ShouldRegisterExactlyTheRouteBeans() {
        assertEquals(
            Set.of(RouteService.class.getName()),
            after.addedKeys(ContextNamespace.APP, before)
        );
        assertEquals(
            Set.of(RouteController.class.getName()),
            after.addedKeys(ContextNamespace.API, before)
        );
    }
}
