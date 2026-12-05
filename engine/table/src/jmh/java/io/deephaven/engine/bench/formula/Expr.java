//
// Copyright (c) 2016-2026 Deephaven Data Labs and Patent Pending
//
package io.deephaven.engine.bench.formula;

import io.deephaven.engine.table.impl.lang.QueryLanguageFunctionUtils;
import io.deephaven.function.Numeric;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.StringConcatFactory;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;

/**
 * DH-24517 spike: a tiny typed expression tree standing in for the parser's future IR. The MH and ASM backends both
 * consume it, binding the same methods javac binds for the generated kernel (checked against FormulaSpikeProbe).
 */
abstract class Expr {
    static final MethodHandles.Lookup LOOKUP = MethodHandles.lookup();
    private static final List<Class<?>> STATIC_IMPORTS =
            List.of(QueryLanguageFunctionUtils.class, Numeric.class);

    abstract Class<?> type();

    /** A handle of type (column types...) -> type(). */
    abstract MethodHandle toHandle(Class<?>[] cols) throws ReflectiveOperationException;

    static Col col(int index, Class<?> type) {
        return new Col(index, type);
    }

    static Lit lit(Object value, Class<?> type) {
        return new Lit(value, type);
    }

    /** An unscoped call, resolved by exact argument types across the static imports, as javac would here. */
    static Call call(String name, Expr... args) {
        return new Call(resolve(STATIC_IMPORTS, name, args), args);
    }

    static Call call(Class<?> owner, String name, Expr... args) {
        return new Call(resolve(List.of(owner), name, args), args);
    }

    static Ternary ternary(Expr cond, Expr a, Expr b) {
        return new Ternary(cond, a, b);
    }

    static Concat concat(Expr s, String suffix) {
        return new Concat(s, suffix);
    }

    private static Method resolve(List<Class<?>> owners, String name, Expr[] args) {
        final Class<?>[] types = Arrays.stream(args).map(Expr::type).toArray(Class<?>[]::new);
        for (final Class<?> owner : owners) {
            try {
                final Method m = owner.getMethod(name, types);
                if (Modifier.isStatic(m.getModifiers())) {
                    return m;
                }
            } catch (NoSuchMethodException ignored) {
            }
        }
        throw new IllegalArgumentException("No exact static " + name + Arrays.toString(types));
    }

    /** Collapses n copies of the column parameters, produced by filterArguments, back into one. */
    static MethodHandle collapse(MethodHandle mh, Class<?>[] cols, int copies) {
        final int[] reorder = new int[cols.length * copies];
        for (int i = 0; i < reorder.length; ++i) {
            reorder[i] = i % cols.length;
        }
        return MethodHandles.permuteArguments(mh, MethodType.methodType(mh.type().returnType(), cols), reorder);
    }

    static final class Col extends Expr {
        final int index;
        final Class<?> type;

        Col(int index, Class<?> type) {
            this.index = index;
            this.type = type;
        }

        @Override
        Class<?> type() {
            return type;
        }

        @Override
        MethodHandle toHandle(Class<?>[] cols) {
            MethodHandle mh = MethodHandles.identity(type);
            mh = MethodHandles.dropArguments(mh, 0, Arrays.copyOfRange(cols, 0, index));
            return MethodHandles.dropArguments(mh, index + 1, Arrays.copyOfRange(cols, index + 1, cols.length));
        }
    }

    static final class Lit extends Expr {
        final Object value;
        final Class<?> type;

        Lit(Object value, Class<?> type) {
            this.value = value;
            this.type = type;
        }

        @Override
        Class<?> type() {
            return type;
        }

        @Override
        MethodHandle toHandle(Class<?>[] cols) {
            return MethodHandles.dropArguments(MethodHandles.constant(type, value), 0, cols);
        }
    }

    static final class Call extends Expr {
        final Method method;
        final Expr[] args;

        Call(Method method, Expr[] args) {
            this.method = method;
            this.args = args;
        }

        @Override
        Class<?> type() {
            return method.getReturnType();
        }

        @Override
        MethodHandle toHandle(Class<?>[] cols) throws ReflectiveOperationException {
            final MethodHandle target = LOOKUP.unreflect(method);
            final MethodHandle[] filters = new MethodHandle[args.length];
            for (int i = 0; i < args.length; ++i) {
                filters[i] = args[i].toHandle(cols);
            }
            return collapseFiltered(target, filters, cols);
        }
    }

    /** filterArguments with filters of type (cols)->Ti on every parameter, then collapse to (cols)->R. */
    static MethodHandle collapseFiltered(MethodHandle target, MethodHandle[] filters, Class<?>[] cols) {
        // Each filter takes all the columns, so first spread each target parameter into the column list.
        MethodHandle mh = target;
        for (int i = filters.length - 1; i >= 0; --i) {
            mh = MethodHandles.collectArguments(mh, i, filters[i]);
        }
        return collapse(mh, cols, filters.length);
    }

    static final class Ternary extends Expr {
        final Expr cond;
        final Expr a;
        final Expr b;

        Ternary(Expr cond, Expr a, Expr b) {
            if (cond.type() != boolean.class || a.type() != b.type()) {
                throw new IllegalArgumentException("spike ternary needs boolean condition and equal branch types");
            }
            this.cond = cond;
            this.a = a;
            this.b = b;
        }

        @Override
        Class<?> type() {
            return a.type();
        }

        @Override
        MethodHandle toHandle(Class<?>[] cols) throws ReflectiveOperationException {
            return MethodHandles.guardWithTest(cond.toHandle(cols), a.toHandle(cols), b.toHandle(cols));
        }
    }

    static final class Concat extends Expr {
        final Expr s;
        final String suffix;

        Concat(Expr s, String suffix) {
            if (s.type() != String.class) {
                throw new IllegalArgumentException("spike concat takes a String");
            }
            this.s = s;
            this.suffix = suffix;
        }

        @Override
        Class<?> type() {
            return String.class;
        }

        /** The recipe javac uses for {@code s + "<suffix>"}. */
        String recipe() {
            return "\u0001" + suffix;
        }

        @Override
        MethodHandle toHandle(Class<?>[] cols) throws ReflectiveOperationException {
            try {
                final MethodHandle target = StringConcatFactory.makeConcatWithConstants(LOOKUP, "concat",
                        MethodType.methodType(String.class, String.class), recipe()).getTarget();
                return collapseFiltered(target, new MethodHandle[] {s.toHandle(cols)}, cols);
            } catch (java.lang.invoke.StringConcatException e) {
                throw new ReflectiveOperationException(e);
            }
        }
    }
}
