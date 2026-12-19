//
// Copyright (c) 2016-2026 Deephaven Data Labs and Patent Pending
//
package io.deephaven.engine.table.impl.lang;

import io.deephaven.util.annotations.InternalUseOnly;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * The methods and constructors a formula calls, each once, in the order the parser first binds them.
 *
 * <p>
 * <b>Note: this class is not part of the public Deephaven API, and may change without notice.</b>
 * </p>
 */
public class FormulaMethodInvocations {
    private final Set<Method> usedMethods = new LinkedHashSet<>();
    private final Set<Constructor<?>> usedConstructors = new LinkedHashSet<>();
    private boolean usedImplicitCalls = false;

    public Set<Method> getUsedMethods() {
        return usedMethods;
    }

    public Set<Constructor<?>> getUsedConstructors() {
        return usedConstructors;
    }

    public boolean hasImplicitCalls() {
        return usedImplicitCalls;
    }

    @InternalUseOnly
    public void add(final Method method) {
        usedMethods.add(method);
    }

    @InternalUseOnly
    public void add(final Constructor<?> constructor) {
        usedConstructors.add(constructor);
    }

    @InternalUseOnly
    public void setUsedImplicitCall() {
        this.usedImplicitCalls = true;
    }
}
