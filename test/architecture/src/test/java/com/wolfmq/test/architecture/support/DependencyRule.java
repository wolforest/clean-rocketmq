package com.wolfmq.test.architecture.support;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ratchet for dependency direction: the violations a rule finds must equal an
 * explicit list of known violations.
 *
 * <ul>
 *   <li>a violation that is not in the list fails the rule, so new dependencies
 *       in a forbidden direction are caught;</li>
 *   <li>a listed violation that no longer exists fails the rule too, so the list
 *       can not go stale.</li>
 * </ul>
 *
 * violations are reported as {@code OriginClass -> TargetClass} with inner
 * classes folded into their top level class, which keeps the list readable and
 * independent of line numbers.
 */
public final class DependencyRule {

    private DependencyRule() {
    }

    /**
     * @param source    classes whose dependencies are inspected
     * @param forbidden dependencies ending at these classes are violations
     */
    public static Set<String> violations(Predicate<JavaClass> source, Predicate<JavaClass> forbidden) {
        SortedSet<String> violations = new TreeSet<>();
        for (JavaClass clazz : WolfmqClasses.all()) {
            if (!source.test(clazz)) {
                continue;
            }
            for (Dependency dependency : clazz.getDirectDependenciesFromSelf()) {
                JavaClass target = dependency.getTargetClass();
                if (!forbidden.test(target)) {
                    continue;
                }
                violations.add(topLevel(clazz) + " -> " + topLevel(target));
            }
        }
        return violations;
    }

    /**
     * @throws AssertionError when {@code actual} and {@code known} differ
     */
    public static void check(String rule, Set<String> actual, Set<String> known) {
        List<String> problems = problems(actual, known);
        assertTrue(problems.isEmpty(), () -> rule + System.lineSeparator() + String.join(System.lineSeparator(), problems));
    }

    /**
     * human readable differences between the violations a rule found and the known list;
     * empty when the rule holds
     */
    public static List<String> problems(Set<String> actual, Set<String> known) {
        SortedSet<String> added = new TreeSet<>(actual);
        added.removeAll(known);

        SortedSet<String> fixed = new TreeSet<>(known);
        fixed.removeAll(actual);

        List<String> problems = new ArrayList<>();
        if (!added.isEmpty()) {
            problems.add("new violations (fix them, or review and add them to the known list):");
            added.forEach(violation -> problems.add("  + " + violation));
        }
        if (!fixed.isEmpty()) {
            problems.add("known violations that no longer exist (remove them from the known list):");
            fixed.forEach(violation -> problems.add("  - " + violation));
        }
        return problems;
    }

    private static String topLevel(JavaClass clazz) {
        String name = clazz.getName();
        int nested = name.indexOf('$');
        return nested < 0 ? name : name.substring(0, nested);
    }
}
