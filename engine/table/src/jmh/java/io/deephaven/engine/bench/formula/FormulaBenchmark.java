//
// Copyright (c) 2016-2026 Deephaven Data Labs and Patent Pending
//
package io.deephaven.engine.bench.formula;

import io.deephaven.chunk.Chunk;
import io.deephaven.chunk.DoubleChunk;
import io.deephaven.chunk.IntChunk;
import io.deephaven.chunk.ObjectChunk;
import io.deephaven.chunk.WritableChunk;
import io.deephaven.chunk.WritableDoubleChunk;
import io.deephaven.chunk.WritableIntChunk;
import io.deephaven.chunk.WritableObjectChunk;
import io.deephaven.chunk.attributes.Values;
import io.deephaven.engine.rowset.RowSequence;
import io.deephaven.engine.table.ChunkSource;
import io.deephaven.engine.table.ColumnSource;
import io.deephaven.engine.table.Table;
import io.deephaven.engine.table.impl.select.DhFormulaColumn;
import io.deephaven.engine.table.impl.select.Formula;
import io.deephaven.engine.table.impl.select.FormulaColumn;
import io.deephaven.engine.table.impl.select.formula.FormulaKernel;
import io.deephaven.engine.testutil.junit4.EngineCleanup;
import io.deephaven.engine.util.TableTools;
import io.deephaven.util.QueryConstants;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OperationsPerInvocation;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.annotations.Warmup;
import org.openjdk.jmh.infra.Blackhole;

import java.lang.reflect.Field;
import java.util.Objects;
import java.util.Random;
import java.util.concurrent.TimeUnit;

/**
 * DH-24517 spike (throwaway): per-row runtime cost of a formula, by how the formula is built and called.
 *
 * <p>
 * Each invocation evaluates {@link #OPS_CHUNKS} chunks of {@link #CHUNK} rows (the select layer's page size), cycling
 * through a data set of {@code chunks} chunks; a small data set keeps inputs in cache so that the measurement is the
 * expression and its calling, not memory bandwidth.
 *
 * <pre>
 * ./gradlew engine-table:jmhJar
 * java -jar engine/table/build/libs/deephaven-engine-table-&lt;version&gt;-jmh.jar FormulaBenchmark
 * </pre>
 */
@Fork(value = 2, jvmArgs = {"-Xms2G", "-Xmx2G"})
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@State(Scope.Benchmark)
public class FormulaBenchmark {
    static {
        System.setProperty("Configuration.rootFile", "dh-tests.prop");
        System.setProperty("workspace", "build/workspace");
    }

    static final int CHUNK = 4096;
    static final int OPS_CHUNKS = 64;

    public enum Variant {
        C0, C1, C2, J0, J1A, J1, A1, A2, M1, M1H, M2, S, M2F, M2T, M2B
    }

    /** Rows per handle invocation for M2B. */
    @Param({"4096"})
    public int block;

    @Param
    public SpikeFormula formula;

    @Param
    public Variant variant;

    @Param({"false"})
    public boolean pollute;

    /** Size of the data set, in chunks. */
    @Param({"64"})
    public int chunks;

    /** Fraction of null inputs, in percent. */
    @Param({"5"})
    public int nullPercent;

    private EngineCleanup engine;
    private Table table;
    private int[] a;
    private int[] b;
    private double[] x;
    private double[] y;
    private double[] d;
    private String[] s;

    /** Driver for the kernel variants. */
    private FormulaKernel kernel;
    private Formula.FillContext kernelContext;
    private Chunk<Values>[][] sources;

    /** Driver for J0/J1A: the engine's own ColumnSource over the generated Formula. */
    private ColumnSource<?> view;
    private ChunkSource.FillContext viewContext;
    private RowSequence[] rowSequences;

    private WritableChunk<Values> dest;
    private int next;

    /** Everything a trial opens, closed at teardown (the engine checks for leaked resources). */
    private static final java.util.List<io.deephaven.util.SafeCloseable> CLOSEABLES = new java.util.ArrayList<>();

    @Setup(Level.Trial)
    public void setup() throws Exception {
        engine = new EngineCleanup();
        engine.setUp();
        makeData();
        rowSequences = new RowSequence[chunks];
        for (int c = 0; c < chunks; ++c) {
            final io.deephaven.engine.rowset.WritableRowSet rs =
                    table.getRowSet().subSetByPositionRange((long) c * CHUNK, (long) (c + 1) * CHUNK);
            CLOSEABLES.add(rs);
            rowSequences[c] = rs;
        }
        dest = makeDest(formula);
        bind(formula, variant);
        verify();

        if (pollute) {
            for (final SpikeFormula other : SpikeFormula.values()) {
                if (other == formula || !other.inPollutionSet()) {
                    continue;
                }
                final FormulaBenchmark p = new FormulaBenchmark();
                p.copyData(this);
                p.dest = makeDest(other);
                p.bind(other, variant);
                for (int rep = 0; rep < 200; ++rep) {
                    p.runChunks(16);
                }
            }
        }
    }

    @TearDown(Level.Trial)
    public void teardown() throws Exception {
        for (final io.deephaven.util.SafeCloseable c : CLOSEABLES) {
            c.close();
        }
        CLOSEABLES.clear();
        engine.tearDown();
    }

    @Benchmark
    @OperationsPerInvocation(OPS_CHUNKS * CHUNK)
    public void evaluate(final Blackhole bh) {
        runChunks(OPS_CHUNKS);
        bh.consume(dest);
    }

    private void runChunks(final int count) {
        for (int j = 0; j < count; ++j) {
            final int c = next;
            next = c + 1 == chunks ? 0 : c + 1;
            if (kernel != null) {
                applyKernel(kernel, kernelContext, dest, sources[c]);
            } else {
                fillView(view, viewContext, dest, rowSequences[c]);
            }
        }
    }

    /** One call site for every kernel, as the engine has (FormulaKernelAdapter). */
    private static void applyKernel(final FormulaKernel kernel, final Formula.FillContext context,
            final WritableChunk<Values> dest, final Chunk<Values>[] sources) {
        dest.setSize(CHUNK);
        kernel.applyFormulaChunk(context, dest, sources);
    }

    /** One call site for every view, as the engine has (the select layer). */
    private static void fillView(final ColumnSource<?> view, final ChunkSource.FillContext context,
            final WritableChunk<Values> dest, final RowSequence rows) {
        view.fillChunk(context, dest, rows);
    }

    // ---- setup

    private void makeData() {
        final int rows = chunks * CHUNK;
        final Random r = new Random(0);
        a = new int[rows];
        b = new int[rows];
        x = new double[rows];
        y = new double[rows];
        d = new double[rows];
        s = new String[rows];
        final String[] strings = new String[1024];
        for (int i = 0; i < strings.length; ++i) {
            strings[i] = "s" + i;
        }
        for (int i = 0; i < rows; ++i) {
            a[i] = isNull(r) ? QueryConstants.NULL_INT : r.nextInt(2000) - 1000;
            b[i] = isNull(r) ? QueryConstants.NULL_INT : r.nextInt(2000) - 1000;
            x[i] = isNull(r) ? QueryConstants.NULL_DOUBLE : r.nextDouble() * 100 - 50;
            y[i] = isNull(r) ? QueryConstants.NULL_DOUBLE : r.nextDouble() * 100 - 50;
            d[i] = isNull(r) ? QueryConstants.NULL_DOUBLE : r.nextDouble() * 100;
            s[i] = isNull(r) ? null : strings[r.nextInt(strings.length)];
        }
        table = TableTools.newTable(TableTools.intCol("A", a), TableTools.intCol("B", b),
                TableTools.doubleCol("X", x), TableTools.doubleCol("Y", y), TableTools.doubleCol("D", d),
                TableTools.stringCol("S", s));
    }

    private boolean isNull(final Random r) {
        return r.nextInt(100) < nullPercent;
    }

    private void copyData(final FormulaBenchmark from) {
        chunks = from.chunks;
        block = from.block;
        a = from.a;
        b = from.b;
        x = from.x;
        y = from.y;
        d = from.d;
        s = from.s;
        table = from.table;
        rowSequences = from.rowSequences;
    }

    private static WritableChunk<Values> makeDest(final SpikeFormula f) {
        final Class<?> rt = f.resultType();
        if (rt == int.class) {
            return WritableIntChunk.writableChunkWrap(new int[CHUNK]);
        } else if (rt == double.class) {
            return WritableDoubleChunk.writableChunkWrap(new double[CHUNK]);
        }
        return WritableObjectChunk.writableChunkWrap(new Object[CHUNK]);
    }

    private Chunk<Values> column(final String name, final int offset) {
        switch (name) {
            case "A":
                return IntChunk.chunkWrap(a, offset, CHUNK);
            case "B":
                return IntChunk.chunkWrap(b, offset, CHUNK);
            case "X":
                return DoubleChunk.chunkWrap(x, offset, CHUNK);
            case "Y":
                return DoubleChunk.chunkWrap(y, offset, CHUNK);
            case "D":
                return DoubleChunk.chunkWrap(d, offset, CHUNK);
            case "S":
                return ObjectChunk.chunkWrap(s, offset, CHUNK);
            default:
                throw new IllegalArgumentException(name);
        }
    }

    @SuppressWarnings("unchecked")
    private void bind(final SpikeFormula f, final Variant v) throws Exception {
        sources = new Chunk[chunks][];
        for (int c = 0; c < chunks; ++c) {
            sources[c] = new Chunk[f.columns.length];
            for (int k = 0; k < f.columns.length; ++k) {
                sources[c][k] = column(f.columns[k], c * CHUNK);
            }
        }
        switch (v) {
            case C0:
                kernel = Controls.c0(f);
                break;
            case C1:
                kernel = Controls.c1(f);
                break;
            case C2:
                kernel = Controls.c2(f);
                break;
            case J0:
                view = engineView(f, false);
                break;
            case J1A:
                view = engineView(f, true);
                break;
            case J1: {
                final ColumnSource<?> adapterView = engineView(f, true);
                final Formula adapter = (Formula) field(adapterView, "formula");
                kernel = (FormulaKernel) field(adapter, "kernel");
                break;
            }
            case A1:
                kernel = AsmKernels.create(f, AsmKernels.Mode.A1);
                break;
            case A2:
                kernel = AsmKernels.create(f, AsmKernels.Mode.A2);
                break;
            case M1:
                kernel = AsmKernels.create(f, AsmKernels.Mode.M1);
                break;
            case M1H:
                kernel = AsmKernels.create(f, AsmKernels.Mode.M1H);
                break;
            case M2:
                kernel = AsmKernels.create(f, AsmKernels.Mode.M2);
                break;
            case S:
                kernel = AsmKernels.create(f, AsmKernels.Mode.S);
                break;
            case M2F:
                kernel = HandleKernels.shared(f);
                break;
            case M2T:
                kernel = HandleKernels.template(f);
                break;
            case M2B:
                kernel = HandleKernels.blocked(f, block);
                break;
            default:
                throw new IllegalArgumentException(v.name());
        }
        if (kernel != null) {
            kernelContext = kernel.makeFillContext(CHUNK);
        } else {
            viewContext = view.makeFillContext(CHUNK);
            CLOSEABLES.add(viewContext);
        }
    }

    private ColumnSource<?> engineView(final SpikeFormula f, final boolean useKernel) {
        final boolean saved = DhFormulaColumn.useKernelFormulasProperty;
        DhFormulaColumn.useKernelFormulasProperty = useKernel;
        try {
            final FormulaColumn fc = FormulaColumn.createFormulaColumn("R", f.text);
            fc.initInputs(table.getRowSet(), table.getColumnSourceMap());
            fc.initDef(table.getDefinition().getColumnNameMap());
            return fc.getDataView();
        } finally {
            DhFormulaColumn.useKernelFormulasProperty = saved;
        }
    }

    private static Object field(final Object o, final String name) throws ReflectiveOperationException {
        Class<?> c = o.getClass();
        while (c != null) {
            try {
                final Field fld = c.getDeclaredField(name);
                fld.setAccessible(true);
                return fld.get(o);
            } catch (NoSuchFieldException e) {
                c = c.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
    }

    /** Checks every chunk of this variant's output against the engine's own javac Formula (J0). */
    private void verify() throws Exception {
        final FormulaBenchmark reference = new FormulaBenchmark();
        reference.copyData(this);
        reference.nullPercent = nullPercent;
        reference.dest = makeDest(formula);
        reference.bind(formula, Variant.J0);
        final boolean isC2 = variant == Variant.C2;
        int nonNull = 0;
        for (int c = 0; c < chunks; ++c) {
            next = c;
            runChunks(1);
            reference.next = c;
            reference.runChunks(1);
            if (dest.size() != CHUNK || reference.dest.size() != CHUNK) {
                throw new IllegalStateException(variant + " " + formula + ": chunk size " + dest.size());
            }
            if (isC2) {
                continue;
            }
            for (int i = 0; i < CHUNK; ++i) {
                final Object got = boxed(dest, i);
                final Object want = boxed(reference.dest, i);
                if (!Objects.equals(got, want)) {
                    throw new IllegalStateException(variant + " " + formula + ": chunk " + c + " row " + i
                            + " got " + got + " want " + want);
                }
                if (!isNullValue(want)) {
                    ++nonNull;
                }
            }
        }
        if (!isC2 && nonNull == 0) {
            throw new IllegalStateException(formula + ": no non-null results; the check proves nothing");
        }
        next = 0;
    }

    private static Object boxed(final WritableChunk<Values> chunk, final int i) {
        switch (chunk.getChunkType()) {
            case Int:
                return chunk.asIntChunk().get(i);
            case Double:
                return chunk.asDoubleChunk().get(i);
            default:
                return chunk.asObjectChunk().get(i);
        }
    }

    private static boolean isNullValue(final Object o) {
        return o == null || Objects.equals(o, QueryConstants.NULL_INT) || Objects.equals(o, QueryConstants.NULL_DOUBLE);
    }
}
