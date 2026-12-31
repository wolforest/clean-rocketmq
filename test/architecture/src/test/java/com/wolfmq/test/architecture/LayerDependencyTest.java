package com.wolfmq.test.architecture;

import com.tngtech.archunit.core.domain.JavaClass;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static com.wolfmq.test.architecture.support.DependencyRule.check;
import static com.wolfmq.test.architecture.support.DependencyRule.violations;
import static com.wolfmq.test.architecture.support.WolfmqClasses.BROKER;
import static com.wolfmq.test.architecture.support.WolfmqClasses.STORE;
import static com.wolfmq.test.architecture.support.WolfmqClasses.inPackage;
import static com.wolfmq.test.architecture.support.WolfmqClasses.layer;

/**
 * the four layers of a business module (docs/article/framework/layering.md):
 * api, domain, infra, server. dependencies point downwards only - server wires
 * the others, api is implemented by domain, domain may use infra, infra depends
 * on nothing above it.
 */
class LayerDependencyTest {

    private static final String BOOTSTRAP_SUFFIX = "Bootstrap";

    /**
     * domain -> server is the one direction that is not clean yet. the four store
     * classes are documented in layering.md §三: they sit on the register and
     * synchronize paths and wait for a domain level interface.
     */
    private static final Set<String> KNOWN_STORE_DOMAIN_TO_SERVER = Set.of(
        "com.wolfmq.store.domain.meta.MetaBootstrap"
            + " -> com.wolfmq.store.server.bootstrap.StoreRegister",
        "com.wolfmq.store.domain.meta.DefaultTopicService"
            + " -> com.wolfmq.store.server.bootstrap.StoreRegister",
        "com.wolfmq.store.domain.messagequeue.queue.EnqueueService"
            + " -> com.wolfmq.store.server.ha.server.replication.ReplicationCoordinator",
        "com.wolfmq.store.domain.messagequeue.MQBootstrap"
            + " -> com.wolfmq.store.server.ha.server.replication.ReplicationCoordinator"
    );

    static Stream<String> businessModules() {
        return Stream.of(BROKER, STORE);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("businessModules")
    void infra_ShouldNotDependOnDomainApiOrServer(String module) {
        Predicate<JavaClass> layersAbove = inPackage(layer(module, "domain"))
            .or(inPackage(layer(module, "api")))
            .or(inPackage(layer(module, "server")));

        check(module + ".infra must not depend on domain / api / server",
            violations(inPackage(layer(module, "infra")), layersAbove),
            Set.of());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("businessModules")
    void api_ShouldNotDependOnInfraOrServer(String module) {
        Predicate<JavaClass> layersBelowApi = inPackage(layer(module, "infra"))
            .or(inPackage(layer(module, "server")));

        check(module + ".api must not depend on infra / server",
            violations(inPackage(layer(module, "api")), layersBelowApi),
            Set.of());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("businessModules")
    void domain_ShouldNotDependOnServer(String module) {
        check(module + ".domain must not depend on server",
            violations(inPackage(layer(module, "domain")), inPackage(layer(module, "server"))),
            STORE.equals(module) ? KNOWN_STORE_DOMAIN_TO_SERVER : Set.of());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("businessModules")
    void onlyBootstrapInDomain_ShouldReachApi(String module) {
        // *Bootstrap classes are the composition root: they register the api
        // implementation (controller / *StoreImpl) into the ApplicationContext
        Predicate<JavaClass> domainOtherThanBootstrap = clazz ->
            inPackage(layer(module, "domain")).test(clazz) && !isBootstrap(clazz);

        check(module + ".domain reaches api only from *Bootstrap classes",
            violations(domainOtherThanBootstrap, inPackage(layer(module, "api"))),
            Set.of());
    }

    private static boolean isBootstrap(JavaClass clazz) {
        String name = clazz.getName();
        String topLevel = name.substring(name.lastIndexOf('.') + 1);
        int nested = topLevel.indexOf('$');
        if (nested >= 0) {
            topLevel = topLevel.substring(0, nested);
        }
        return topLevel.endsWith(BOOTSTRAP_SUFFIX);
    }
}
