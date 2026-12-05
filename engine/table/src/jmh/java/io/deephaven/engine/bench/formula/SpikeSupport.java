//
// Copyright (c) 2016-2026 Deephaven Data Labs and Patent Pending
//
package io.deephaven.engine.bench.formula;

import io.deephaven.engine.table.impl.select.Formula;

import java.lang.invoke.MethodHandle;

/**
 * DH-24517 spike: public hooks for generated classes, which may live in another class loader and so in another runtime
 * package.
 */
public final class SpikeSupport {
    public static final Formula.FillContext NO_CONTEXT = Controls.NO_CONTEXT;

    private static MethodHandle next;

    private SpikeSupport() {}

    /** Called by a generated class's static initializer: the handle staged for it by {@link #stage}. */
    public static synchronized MethodHandle take() {
        final MethodHandle mh = next;
        if (mh == null) {
            throw new IllegalStateException("no handle staged");
        }
        next = null;
        return mh;
    }

    static synchronized void stage(MethodHandle mh) {
        next = mh;
    }
}
