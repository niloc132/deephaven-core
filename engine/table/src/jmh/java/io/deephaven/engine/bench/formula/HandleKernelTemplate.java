//
// Copyright (c) 2016-2026 Deephaven Data Labs and Patent Pending
//
package io.deephaven.engine.bench.formula;

import io.deephaven.chunk.Chunk;
import io.deephaven.chunk.WritableChunk;
import io.deephaven.chunk.attributes.Values;
import io.deephaven.engine.table.impl.select.Formula;
import io.deephaven.engine.table.impl.select.formula.FormulaKernel;

import java.lang.constant.ConstantDescs;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;

/**
 * DH-24517 spike (SM2T): never loaded as itself. {@link HandleKernels#template} reads these bytes and defines them as a
 * hidden class once per formula, so each copy's {@link #MH} is a static final constant with that formula's loop.
 */
public final class HandleKernelTemplate implements FormulaKernel {
    private static final MethodHandle MH;

    static {
        try {
            MH = MethodHandles.classData(MethodHandles.lookup(), ConstantDescs.DEFAULT_NAME, MethodHandle.class);
        } catch (IllegalAccessException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    public HandleKernelTemplate() {}

    @Override
    public Formula.FillContext makeFillContext(int chunkCapacity) {
        return SpikeSupport.NO_CONTEXT;
    }

    @Override
    public void applyFormulaChunk(Formula.FillContext context, WritableChunk<? super Values> destination,
            Chunk<? extends Values>[] sources) {
        try {
            MH.invokeExact((Chunk[]) sources, (WritableChunk) destination, destination.size());
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }
}
