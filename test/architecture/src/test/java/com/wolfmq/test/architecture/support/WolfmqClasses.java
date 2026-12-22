package com.wolfmq.test.architecture.support;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;

/**
 * imports the production classes of the five wolfmq modules once per JVM,
 * so every dependency rule analyses the same class graph.
 *
 * <p>a module is identified by its root package. the mapping is 1:1, except that
 * rpc also owns the generated {@code apache.rocketmq.v2} stubs.
 */
public final class WolfmqClasses {

    public static final String COMMON = "common";
    public static final String RPC = "rpc";
    public static final String REGISTRY = "registry";
    public static final String STORE = "store";
    public static final String BROKER = "broker";

    private static final String DOMAIN_PACKAGE = ".domain.";

    private static final Map<String, String> ROOT_PACKAGES = new LinkedHashMap<>();

    static {
        ROOT_PACKAGES.put("com.wolfmq.common.", COMMON);
        ROOT_PACKAGES.put("com.wolfmq.rpc.", RPC);
        ROOT_PACKAGES.put("apache.rocketmq.", RPC);
        ROOT_PACKAGES.put("com.wolfmq.registry.", REGISTRY);
        ROOT_PACKAGES.put("com.wolfmq.store.", STORE);
        ROOT_PACKAGES.put("com.wolfmq.broker.", BROKER);
    }

    private static final JavaClasses CLASSES = new ClassFileImporter().importPackages(
        "com.wolfmq.common", "com.wolfmq.rpc", "apache.rocketmq",
        "com.wolfmq.registry", "com.wolfmq.store", "com.wolfmq.broker"
    );

    private WolfmqClasses() {
    }

    public static JavaClasses all() {
        return CLASSES;
    }

    /**
     * @return the module a class belongs to, or null outside wolfmq (JDK, netty, grpc ...)
     */
    public static String moduleOf(JavaClass clazz) {
        String name = clazz.getName();
        for (Map.Entry<String, String> root : ROOT_PACKAGES.entrySet()) {
            if (name.startsWith(root.getKey())) {
                return root.getValue();
            }
        }
        return null;
    }

    /**
     * @return the sub domain below {@code com.wolfmq.<module>.domain}
     *         (e.g. {@code messagequeue}), or null outside any domain package
     */
    public static String subDomainOf(JavaClass clazz) {
        for (String module : new String[] {BROKER, STORE}) {
            String prefix = "com.wolfmq." + module + DOMAIN_PACKAGE;
            String name = clazz.getName();
            if (!name.startsWith(prefix)) {
                continue;
            }
            int start = prefix.length();
            int end = name.indexOf('.', start);
            return end < 0 ? null : name.substring(start, end);
        }
        return null;
    }

    public static Predicate<JavaClass> inModule(String module) {
        return clazz -> module.equals(moduleOf(clazz));
    }

    public static Predicate<JavaClass> inPackage(String packagePrefix) {
        return clazz -> clazz.getName().startsWith(packagePrefix);
    }

    /**
     * package prefix of one of the four layers, e.g. {@code com.wolfmq.store.domain.}
     */
    public static String layer(String module, String layer) {
        return "com.wolfmq." + module + "." + layer + ".";
    }

    /**
     * package prefix of a sub domain, e.g. {@code com.wolfmq.store.domain.meta.}
     */
    public static String subDomain(String module, String subDomain) {
        return "com.wolfmq." + module + DOMAIN_PACKAGE + subDomain + ".";
    }
}
