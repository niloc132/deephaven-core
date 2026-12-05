//
// Copyright (c) 2016-2026 Deephaven Data Labs and Patent Pending
//
package io.deephaven.engine.bench.formula;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Arrays;

import static io.deephaven.engine.bench.formula.AsmKernels.chunkClass;
import static io.deephaven.engine.bench.formula.AsmKernels.writableChunkClass;

/**
 * DH-24517 spike: the whole chunk loop as one MethodHandle, (chunks..., dest, size) -> void, built with
 * MethodHandles.countedLoop around a body that reads each chunk at i, evaluates the expression and sets dest[i].
 */
final class MhLoops {
    private MhLoops() {}

    static MethodHandle loop(SpikeFormula f, Expr expr) throws ReflectiveOperationException {
        return loop(f, expr, false);
    }

    /**
     * @param ranged false: (chunks..., dest, int size), rows [0, size). true: (chunks..., dest, int start, int end),
     *        rows [start, end).
     */
    static MethodHandle loop(SpikeFormula f, Expr expr, boolean ranged) throws ReflectiveOperationException {
        final MethodHandles.Lookup lookup = MethodHandles.publicLookup();
        final Class<?>[] types = f.types;
        final int n = types.length;
        final Class<?> rt = expr.type();
        final Class<?> destClass = writableChunkClass(rt);

        // loop parameters A...: (C1..Cn, D, int size) or (C1..Cn, D, int start, int end)
        final Class<?>[] loopParams = new Class<?>[ranged ? n + 3 : n + 2];
        for (int k = 0; k < n; ++k) {
            loopParams[k] = chunkClass(types[k]);
        }
        loopParams[n] = destClass;
        loopParams[n + 1] = int.class;
        if (ranged) {
            loopParams[n + 2] = int.class;
        }
        // body parameters: (int i, A...)
        final Class<?>[] bodyParams = new Class<?>[loopParams.length + 1];
        bodyParams[0] = int.class;
        System.arraycopy(loopParams, 0, bodyParams, 1, loopParams.length);

        // value_k: (int i, A...) -> Tk, from chunk_k.get(i)
        final MethodHandle[] values = new MethodHandle[n];
        for (int k = 0; k < n; ++k) {
            final Class<?> erased = types[k].isPrimitive() ? types[k] : Object.class;
            MethodHandle get =
                    lookup.findVirtual(chunkClass(types[k]), "get", MethodType.methodType(erased, int.class));
            get = get.asType(MethodType.methodType(types[k], chunkClass(types[k]), int.class));
            values[k] = MethodHandles.permuteArguments(get, MethodType.methodType(types[k], bodyParams), 1 + k, 0);
        }

        // expression over the body parameters
        MethodHandle exprBody = expr.toHandle(types);
        for (int k = n - 1; k >= 0; --k) {
            exprBody = MethodHandles.collectArguments(exprBody, k, values[k]);
        }
        exprBody = Expr.collapse(exprBody, bodyParams, n);

        // dest.set(i, value): (D, int, R) -> void
        final Class<?> erasedRt = rt.isPrimitive() ? rt : Object.class;
        MethodHandle set =
                lookup.findVirtual(destClass, "set", MethodType.methodType(void.class, int.class, erasedRt));
        set = set.asType(MethodType.methodType(void.class, destClass, int.class, rt));
        // (D, int, bodyParams...) -> void
        MethodHandle body = MethodHandles.collectArguments(set, 2, exprBody);
        final int[] reorder = new int[2 + bodyParams.length];
        reorder[0] = 1 + n; // D
        reorder[1] = 0; // i
        for (int p = 0; p < bodyParams.length; ++p) {
            reorder[2 + p] = p;
        }
        body = MethodHandles.permuteArguments(body, MethodType.methodType(void.class, bodyParams), reorder);

        if (ranged) {
            final MethodHandle start = MethodHandles.dropArguments(
                    MethodHandles.dropArguments(MethodHandles.identity(int.class), 0,
                            Arrays.copyOfRange(loopParams, 0, n + 1)),
                    n + 2, int.class);
            final MethodHandle end = MethodHandles.dropArguments(MethodHandles.identity(int.class), 0,
                    Arrays.copyOfRange(loopParams, 0, n + 2));
            return MethodHandles.countedLoop(start, end, null, body);
        }
        final MethodHandle iterations = MethodHandles.dropArguments(MethodHandles.identity(int.class), 0,
                Arrays.copyOfRange(loopParams, 0, n + 1));
        return MethodHandles.countedLoop(iterations, null, body);
    }
}
