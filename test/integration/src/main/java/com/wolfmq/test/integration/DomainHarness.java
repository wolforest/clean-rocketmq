package com.wolfmq.test.integration;

import cn.coderule.common.arch.container.ApplicationContext;
import cn.coderule.common.arch.component.Lifecycle;
import com.wolfmq.common.foundation.constant.ContextNamespace;
import java.util.List;

/**
 * boots a prefix of a module's domain bootstrap chain exactly the way its
 * ComponentRegister assembles it, one initialize() at a time, so a test can
 * snapshot what a single bootstrap adds to the ApplicationContext.
 *
 * <p>LifecycleManager has no per-component initialize, but every bootstrap has
 * a public (ApplicationContext) constructor and the chain order is fixed, so
 * the assembly is replicated here in that same order.
 */
public abstract class DomainHarness {

    private final ApplicationContext context;
    private final List<Lifecycle> chain;
    private int nextToInitialize = 0;

    protected DomainHarness(ApplicationContext context, List<Lifecycle> chain) {
        this.context = context;
        this.chain = List.copyOf(chain);
    }

    public final ApplicationContext context() {
        return context;
    }

    public final ContextSnapshots snapshot() {
        return ContextSnapshots.of(context, ContextNamespace.APP, ContextNamespace.API);
    }

    /**
     * initializes every bootstrap before the target, the target itself not yet
     */
    public final void initializeUpTo(Class<?> target) {
        while (nextToInitialize < indexOf(target)) {
            initialize(chain.get(nextToInitialize));
            nextToInitialize++;
        }
    }

    /**
     * snapshots, initializes exactly the target, and returns the snapshot taken
     * before it - the diff of the two is what the target registered
     */
    public final ContextSnapshots initializeTarget(Class<?> target) {
        int targetIndex = indexOf(target);
        if (targetIndex != nextToInitialize) {
            throw new IllegalStateException(target.getSimpleName()
                + " must be initialized in chain order; the next bootstrap in line is index "
                + nextToInitialize);
        }

        ContextSnapshots before = snapshot();
        initialize(chain.get(nextToInitialize));
        nextToInitialize++;
        return before;
    }

    private void initialize(Lifecycle bootstrap) {
        try {
            bootstrap.initialize();
        } catch (Exception e) {
            throw new IllegalStateException(bootstrap.getClass().getSimpleName() + ".initialize() failed", e);
        }
    }

    private int indexOf(Class<?> target) {
        for (int i = 0; i < chain.size(); i++) {
            if (chain.get(i).getClass().equals(target)) {
                return i;
            }
        }
        throw new IllegalArgumentException(target.getSimpleName() + " is not part of this chain");
    }
}
