package com.wolfmq.test.architecture;

import com.tngtech.archunit.core.domain.JavaClass;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static com.wolfmq.test.architecture.support.DependencyRule.check;
import static com.wolfmq.test.architecture.support.DependencyRule.violations;
import static com.wolfmq.test.architecture.support.WolfmqClasses.BROKER;
import static com.wolfmq.test.architecture.support.WolfmqClasses.STORE;
import static com.wolfmq.test.architecture.support.WolfmqClasses.all;
import static com.wolfmq.test.architecture.support.WolfmqClasses.inModule;
import static com.wolfmq.test.architecture.support.WolfmqClasses.inPackage;
import static com.wolfmq.test.architecture.support.WolfmqClasses.moduleOf;
import static com.wolfmq.test.architecture.support.WolfmqClasses.subDomain;
import static com.wolfmq.test.architecture.support.WolfmqClasses.subDomainOf;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * direction between the sub domains below {@code domain/}
 * (docs/project/design/*-domain-dependency-analysis.md). a sub domain may only
 * depend on the sub domains listed for it; everything else inside the same
 * domain package is a violation.
 */
class SubDomainDependencyTest {

    /** broker sub domain -> the broker sub domains it may depend on; route is the common upstream */
    private static final Map<String, Set<String>> BROKER_ALLOWED = Map.of(
        "route", Set.of(),
        "consumer", Set.of("route"),
        "producer", Set.of("route", "transaction"),
        "timer", Set.of("producer"),
        "transaction", Set.of("producer")
    );

    /**
     * store sub domain -> the store sub domains it may depend on. offset and
     * retention are leaves; commitlog and the dispatcher use offset's codec;
     * the dispatcher sits on top of the commitlog it reads; consumequeue and
     * index only reach the dispatcher to register their commit handler.
     */
    private static final Map<String, Set<String>> STORE_ALLOWED = Map.of(
        "commitlog", Set.of("offset"),
        "consumequeue", Set.of("dispatcher"),
        "dispatcher", Set.of("commitlog", "offset"),
        "index", Set.of("dispatcher"),
        "messagequeue", Set.of("commitlog", "consumequeue"),
        "meta", Set.of(),
        "offset", Set.of(),
        "retention", Set.of(),
        "timer", Set.of("messagequeue")
    );

    private static final String COMMIT_LOG_PACKAGE = subDomain(STORE, "commitlog");
    private static final String COMMIT_LOG_FACADE = COMMIT_LOG_PACKAGE + "CommitLogFacade";

    private static final String CONSUME_QUEUE_FACADE =
        subDomain(STORE, "consumequeue") + "service.ConsumeQueueFacade";

    /**
     * the only two meta -> consumequeue dependencies, both on the register path: meta
     * gets the consume queue facade by start phase injection
     * (store-domain-dependency-analysis.md §二/§五). anything beyond these two pairs
     * needs a review before it is added here.
     */
    private static final Set<String> KNOWN_STORE_META_TO_CONSUME_QUEUE = Set.of(
        "com.wolfmq.store.domain.meta.MetaBootstrap -> " + CONSUME_QUEUE_FACADE,
        "com.wolfmq.store.domain.meta.DefaultTopicService -> " + CONSUME_QUEUE_FACADE
    );

    static Stream<String> brokerSubDomains() {
        return BROKER_ALLOWED.keySet().stream().sorted();
    }

    static Stream<String> storeSubDomains() {
        return STORE_ALLOWED.keySet().stream().sorted();
    }

    /**
     * a new sub domain must get its own entry, otherwise it is not guarded by any rule
     */
    @Test
    void subDomains_ShouldAllBeCoveredByRules() {
        Set<String> brokerSubDomains = new TreeSet<>();
        Set<String> storeSubDomains = new TreeSet<>();
        for (JavaClass clazz : all()) {
            String sub = subDomainOf(clazz);
            if (sub == null) {
                continue;
            }
            if (BROKER.equals(moduleOf(clazz))) {
                brokerSubDomains.add(sub);
            } else if (STORE.equals(moduleOf(clazz))) {
                storeSubDomains.add(sub);
            }
        }

        assertEquals(BROKER_ALLOWED.keySet(), brokerSubDomains, "add the new broker sub domain to BROKER_ALLOWED");
        assertEquals(STORE_ALLOWED.keySet(), storeSubDomains, "add the new store sub domain to STORE_ALLOWED");
    }

    @ParameterizedTest(name = "broker.{0}")
    @MethodSource("brokerSubDomains")
    void brokerSubDomain_ShouldOnlyDependOnAllowedSubDomains(String subDomain) {
        assertSubDomainStaysWithin(BROKER, subDomain, BROKER_ALLOWED.get(subDomain), Set.of());
    }

    @ParameterizedTest(name = "store.{0}")
    @MethodSource("storeSubDomains")
    void storeSubDomain_ShouldOnlyDependOnAllowedSubDomains(String subDomain) {
        Set<String> known = "meta".equals(subDomain) ? KNOWN_STORE_META_TO_CONSUME_QUEUE : Set.of();
        assertSubDomainStaysWithin(STORE, subDomain, STORE_ALLOWED.get(subDomain), known);
    }

    @Test
    void commitLogFile_ShouldBeReferencedOnlyByCommitLogAndDispatcher() {
        // the dispatcher reads raw records file by file, the one place that
        // bypasses CommitLogFacade on purpose
        Predicate<JavaClass> outsideCommitLogAndDispatcher = clazz ->
            !inPackage(COMMIT_LOG_PACKAGE).test(clazz)
                && !inPackage(subDomain(STORE, "dispatcher")).test(clazz);

        check("commitlog.file is referenced only by commitlog and dispatcher",
            violations(outsideCommitLogAndDispatcher, inPackage(COMMIT_LOG_PACKAGE + "file")),
            Set.of());
    }

    @Test
    void messageQueue_ShouldReachCommitLogOnlyThroughCommitLogFacade() {
        Predicate<JavaClass> commitLogOtherThanFacade = clazz ->
            inPackage(COMMIT_LOG_PACKAGE).test(clazz)
                && !clazz.getName().startsWith(COMMIT_LOG_FACADE);

        check("messagequeue reaches commitlog only through CommitLogFacade",
            violations(inPackage(subDomain(STORE, "messagequeue")), commitLogOtherThanFacade),
            Set.of());
    }

    private static void assertSubDomainStaysWithin(
        String module, String subDomain, Set<String> allowed, Set<String> known
    ) {
        Predicate<JavaClass> source = clazz ->
            module.equals(moduleOf(clazz)) && subDomain.equals(subDomainOf(clazz));
        Predicate<JavaClass> siblingNotInAllowList = clazz -> {
            String target = subDomainOf(clazz);
            return module.equals(moduleOf(clazz))
                && target != null
                && !target.equals(subDomain)
                && !allowed.contains(target);
        };

        check(module + ".domain." + subDomain + " may only depend on " + allowed,
            violations(source, siblingNotInAllowList),
            known);
    }
}
