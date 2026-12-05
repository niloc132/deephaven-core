//
// Copyright (c) 2016-2026 Deephaven Data Labs and Patent Pending
//
package io.deephaven.engine.bench.formula;

import io.deephaven.chunk.Chunk;
import io.deephaven.chunk.WritableChunk;
import io.deephaven.chunk.attributes.Values;
import io.deephaven.engine.table.impl.select.Formula;
import io.deephaven.engine.table.impl.select.formula.FormulaKernel;

import java.io.IOException;
import java.io.InputStream;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Arrays;

/**
 * DH-24517 spike: a whole-loop MethodHandle adapted to one uniform type, (Chunk[], WritableChunk, int) -> void, so that
 * a single hand-written class can run any formula. M2F holds it in an instance field of one shared class; M2T defines a
 * precompiled template class as a hidden class per formula, holding it in a static final read from class data.
 */
final class HandleKernels {
    static final MethodType UNIFORM = MethodType.methodType(void.class, Chunk[].class, WritableChunk.class, int.class);

    private static final byte[] TEMPLATE_BYTES = readTemplate();

    private HandleKernels() {}

    static MethodHandle uniformLoop(SpikeFormula f) throws ReflectiveOperationException {
        final MethodHandle loop = MhLoops.loop(f, f.expr());
        final int n = f.types.length;
        final Class<?>[] params = new Class<?>[n + 2];
        Arrays.fill(params, 0, n, Chunk.class);
        params[n] = WritableChunk.class;
        params[n + 1] = int.class;
        return loop.asType(MethodType.methodType(void.class, params)).asSpreader(0, Chunk[].class, n);
    }

    /** (Chunk[], WritableChunk, int start, int end) -> void: the M2 loop over rows [start, end). */
    static MethodHandle uniformRangedLoop(SpikeFormula f) throws ReflectiveOperationException {
        final MethodHandle loop = MhLoops.loop(f, f.expr(), true);
        final int n = f.types.length;
        final Class<?>[] params = new Class<?>[n + 3];
        Arrays.fill(params, 0, n, Chunk.class);
        params[n] = WritableChunk.class;
        params[n + 1] = int.class;
        params[n + 2] = int.class;
        return loop.asType(MethodType.methodType(void.class, params)).asSpreader(0, Chunk[].class, n);
    }

    /**
     * M2B: M2F, but the shared class invokes the field-held loop handle once per block of {@code block} rows, so the
     * number of non-constant invocations per chunk is CHUNK / block (block 1: once per row, like S).
     */
    static FormulaKernel blocked(SpikeFormula f, int block) throws ReflectiveOperationException {
        return new BlockedHandleKernel(uniformRangedLoop(f), block);
    }

    static final class BlockedHandleKernel implements FormulaKernel {
        private final MethodHandle mh;
        private final int block;

        BlockedHandleKernel(MethodHandle mh, int block) {
            this.mh = mh;
            this.block = block;
        }

        @Override
        public Formula.FillContext makeFillContext(int chunkCapacity) {
            return SpikeSupport.NO_CONTEXT;
        }

        @Override
        public void applyFormulaChunk(Formula.FillContext context, WritableChunk<? super Values> destination,
                Chunk<? extends Values>[] sources) {
            final int size = destination.size();
            try {
                for (int start = 0; start < size; start += block) {
                    mh.invokeExact((Chunk[]) sources, (WritableChunk) destination, start,
                            Math.min(start + block, size));
                }
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Throwable t) {
                throw new IllegalStateException(t);
            }
        }
    }

    /** M2F: one class for every formula; the handle is an instance field, so not a JIT constant at the call site. */
    static FormulaKernel shared(SpikeFormula f) throws ReflectiveOperationException {
        return new SharedHandleKernel(uniformLoop(f));
    }

    /** M2T: the same template bytes defined as a hidden class per formula, the handle as its class data. */
    static FormulaKernel template(SpikeFormula f) throws ReflectiveOperationException {
        final MethodHandles.Lookup hidden =
                MethodHandles.lookup().defineHiddenClassWithClassData(TEMPLATE_BYTES, uniformLoop(f), true);
        return (FormulaKernel) hidden.lookupClass().getDeclaredConstructor().newInstance();
    }

    private static byte[] readTemplate() {
        try (InputStream in = HandleKernels.class.getResourceAsStream("HandleKernelTemplate.class")) {
            if (in == null) {
                throw new IllegalStateException("HandleKernelTemplate.class not found");
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static final class SharedHandleKernel implements FormulaKernel {
        private final MethodHandle mh;

        SharedHandleKernel(MethodHandle mh) {
            this.mh = mh;
        }

        @Override
        public Formula.FillContext makeFillContext(int chunkCapacity) {
            return SpikeSupport.NO_CONTEXT;
        }

        @Override
        public void applyFormulaChunk(Formula.FillContext context, WritableChunk<? super Values> destination,
                Chunk<? extends Values>[] sources) {
            try {
                mh.invokeExact((Chunk[]) sources, (WritableChunk) destination, destination.size());
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Throwable t) {
                throw new IllegalStateException(t);
            }
        }
    }
}
