package com.wolfmq.test.integration;

import cn.coderule.common.arch.container.ApplicationContext;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * deep copy of what an ApplicationContext registered, per namespace.
 *
 * <p>ApplicationContext.getBeanMap(namespace) hands out the live map, so comparing
 * two "snapshots" taken from it directly would always be equal. a snapshot keeps
 * the registration keys (the fully qualified name of the key class) and the
 * beans registered under each key, compared by identity: a bean replaced under
 * the same key shows up as a difference too.
 */
public final class ContextSnapshots {

    private final Map<String, Map<String, Set<Object>>> beans = new TreeMap<>();

    private ContextSnapshots() {
    }

    public static ContextSnapshots of(ApplicationContext context, String... namespaces) {
        ContextSnapshots snapshot = new ContextSnapshots();
        for (String namespace : namespaces) {
            Map<String, Set<Object>> registered = new TreeMap<>();
            context.getBeanMap(namespace).forEach((key, beansUnderKey) -> registered.put(key, copy(beansUnderKey)));
            snapshot.beans.put(namespace, registered);
        }
        return snapshot;
    }

    /**
     * @return every registration key of the namespace, sorted
     */
    public Set<String> keys(String namespace) {
        return beans.getOrDefault(namespace, Map.of()).keySet();
    }

    public boolean has(String namespace, String key) {
        return keys(namespace).contains(key);
    }

    /**
     * @return the registration keys added to the namespace between the earlier snapshot and this one
     */
    public Set<String> addedKeys(String namespace, ContextSnapshots earlier) {
        Set<String> added = new TreeSet<>(keys(namespace));
        added.removeAll(earlier.keys(namespace));
        return added;
    }

    public List<String> missing(String namespace, Class<?>... keyClasses) {
        List<String> missing = new ArrayList<>();
        for (Class<?> keyClass : keyClasses) {
            if (!has(namespace, keyClass.getName())) {
                missing.add(keyClass.getName());
            }
        }
        return missing;
    }

    /**
     * @return registrations added / removed / replaced between this snapshot and {@code later}
     */
    public List<String> diff(ContextSnapshots later) {
        List<String> diff = new ArrayList<>();
        Set<String> namespaces = new TreeSet<>(beans.keySet());
        namespaces.addAll(later.beans.keySet());

        for (String namespace : namespaces) {
            diff.addAll(diffNamespace(namespace, later.beans.getOrDefault(namespace, Map.of())));
        }
        return diff;
    }

    public boolean sameAs(ContextSnapshots later) {
        return diff(later).isEmpty();
    }

    private List<String> diffNamespace(String namespace, Map<String, Set<Object>> later) {
        Map<String, Set<Object>> earlier = beans.getOrDefault(namespace, Map.of());
        Set<String> keys = new TreeSet<>(earlier.keySet());
        keys.addAll(later.keySet());

        List<String> diff = new ArrayList<>();
        for (String key : keys) {
            boolean was = earlier.containsKey(key);
            boolean is = later.containsKey(key);
            if (was && !is) {
                diff.add(namespace + " " + key + ": removed");
            } else if (!was && is) {
                diff.add(namespace + " " + key + ": added");
            } else if (!sameBeans(earlier.get(key), later.get(key))) {
                diff.add(namespace + " " + key + ": replaced");
            }
        }
        return diff;
    }

    private static boolean sameBeans(Set<Object> earlier, Set<Object> later) {
        if (earlier.size() != later.size()) {
            return false;
        }
        Set<Object> remaining = copy(later);
        remaining.removeAll(earlier);
        return remaining.isEmpty();
    }

    private static Set<Object> copy(Set<Object> registered) {
        Set<Object> copy = Collections.newSetFromMap(new IdentityHashMap<>());
        copy.addAll(registered);
        return copy;
    }
}
