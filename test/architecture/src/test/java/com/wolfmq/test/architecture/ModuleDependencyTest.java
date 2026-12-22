package com.wolfmq.test.architecture;

import com.tngtech.archunit.core.domain.JavaClass;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

import org.junit.jupiter.api.Test;

import static com.wolfmq.test.architecture.support.DependencyRule.check;
import static com.wolfmq.test.architecture.support.DependencyRule.problems;
import static com.wolfmq.test.architecture.support.DependencyRule.violations;
import static com.wolfmq.test.architecture.support.WolfmqClasses.BROKER;
import static com.wolfmq.test.architecture.support.WolfmqClasses.COMMON;
import static com.wolfmq.test.architecture.support.WolfmqClasses.REGISTRY;
import static com.wolfmq.test.architecture.support.WolfmqClasses.RPC;
import static com.wolfmq.test.architecture.support.WolfmqClasses.STORE;
import static com.wolfmq.test.architecture.support.WolfmqClasses.all;
import static com.wolfmq.test.architecture.support.WolfmqClasses.inModule;
import static com.wolfmq.test.architecture.support.WolfmqClasses.inPackage;
import static com.wolfmq.test.architecture.support.WolfmqClasses.moduleOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * module level dependency direction (docs/article/framework/layering.md §四):
 * common is the shared kernel, rpc sits on it, registry and store are peers that
 * only share common and rpc, and the single upward edge is broker -> store
 * (embedded deployment).
 */
class ModuleDependencyTest {

    /** module -> the modules it may depend on */
    private static final Map<String, Set<String>> ALLOWED = Map.of(
        COMMON, Set.of(),
        RPC, Set.of(COMMON),
        REGISTRY, Set.of(COMMON, RPC),
        STORE, Set.of(COMMON, RPC),
        BROKER, Set.of(COMMON, RPC, STORE)
    );

    private static final String EMBED_STORE_BOOTSTRAP = "com.wolfmq.broker.infra.embed.EmbedStoreBootstrap";

    /**
     * guards against an empty import, which would make every rule green
     */
    @Test
    void import_ShouldCoverAllFiveModules() {
        Map<String, Integer> classesPerModule = new TreeMap<>();
        for (JavaClass clazz : all()) {
            String module = moduleOf(clazz);
            if (module != null) {
                classesPerModule.merge(module, 1, Integer::sum);
            }
        }

        assertEquals(ALLOWED.keySet(), classesPerModule.keySet());
        classesPerModule.forEach((module, classes) ->
            assertTrue(classes > 30, module + " imported only " + classes + " classes")
        );
    }

    @Test
    void common_ShouldDependOnNoOtherModule() {
        assertModuleStaysWithin(COMMON);
    }

    @Test
    void rpc_ShouldDependOnlyOnCommon() {
        assertModuleStaysWithin(RPC);
    }

    @Test
    void registry_ShouldDependOnlyOnCommonAndRpc() {
        assertModuleStaysWithin(REGISTRY);
    }

    @Test
    void store_ShouldDependOnlyOnCommonAndRpc() {
        assertModuleStaysWithin(STORE);
    }

    @Test
    void broker_ShouldDependOnlyOnCommonRpcAndStore() {
        assertModuleStaysWithin(BROKER);
    }

    @Test
    void broker_ShouldReachStoreOnlyThroughEmbedStoreBootstrap() {
        Predicate<JavaClass> brokerOtherThanTheBridge = clazz ->
            BROKER.equals(moduleOf(clazz)) && !clazz.getName().startsWith(EMBED_STORE_BOOTSTRAP);

        check("only EmbedStoreBootstrap may depend on store",
            violations(brokerOtherThanTheBridge, inModule(STORE)),
            Set.of());

        assertEquals(Set.of(EMBED_STORE_BOOTSTRAP + " -> com.wolfmq.store.Store"),
            violations(inPackage(EMBED_STORE_BOOTSTRAP), inModule(STORE)),
            "the single broker -> store bridge");
    }

    @Test
    void ruleEngine_ShouldReportNewAndFixedViolations() {
        List<String> problems = problems(Set.of("A -> B", "A -> C"), Set.of("A -> B", "A -> D"));

        assertEquals(List.of(
            "new violations (fix them, or review and add them to the known list):",
            "  + A -> C",
            "known violations that no longer exist (remove them from the known list):",
            "  - A -> D"), problems);

        assertTrue(problems(Set.of("A -> B"), Set.of("A -> B")).isEmpty());
    }

    private static void assertModuleStaysWithin(String module) {
        Set<String> allowed = ALLOWED.get(module);

        Predicate<JavaClass> reachesModuleOtherThan = clazz -> {
            String target = moduleOf(clazz);
            return target != null && !target.equals(module) && !allowed.contains(target);
        };

        check(module + " may only depend on " + (allowed.isEmpty() ? "itself" : allowed),
            violations(inModule(module), reachesModuleOtherThan),
            Set.of());
    }
}
