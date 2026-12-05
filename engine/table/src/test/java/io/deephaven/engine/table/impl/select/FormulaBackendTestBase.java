//
// Copyright (c) 2016-2026 Deephaven Data Labs and Patent Pending
//
package io.deephaven.engine.table.impl.select;

import io.deephaven.engine.table.ColumnSource;
import io.deephaven.engine.table.Table;
import io.deephaven.engine.testutil.junit4.EngineCleanup;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Rule;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

/**
 * Runs each test under every formula backend, checking an expression both as a column formula and as a
 * {@link ConditionFilter}.
 */
@RunWith(Parameterized.class)
public abstract class FormulaBackendTestBase {

    public enum Backend {
        JAVAC(false, true), JAVAC_KERNEL(true, true),
        /** The replacement backend; skipped until it exists. */
        HANDLES(false, false);

        private final boolean useKernelFormulas;
        private final boolean available;

        Backend(final boolean useKernelFormulas, final boolean available) {
            this.useKernelFormulas = useKernelFormulas;
            this.available = available;
        }
    }

    @Parameterized.Parameters(name = "{0}")
    public static Collection<Object[]> backends() {
        final List<Object[]> result = new ArrayList<>();
        for (final Backend backend : Backend.values()) {
            result.add(new Object[] {backend});
        }
        return result;
    }

    @Rule
    public final EngineCleanup base = new EngineCleanup();

    @Parameterized.Parameter
    public Backend backend;

    private boolean savedUseKernelFormulas;

    @Before
    public void setUpBackend() {
        Assume.assumeTrue(backend + " is not built yet", backend.available);
        savedUseKernelFormulas = DhFormulaColumn.useKernelFormulasProperty;
        DhFormulaColumn.useKernelFormulasProperty = backend.useKernelFormulas;
    }

    @After
    public void tearDownBackend() {
        if (backend.available) {
            DhFormulaColumn.useKernelFormulasProperty = savedUseKernelFormulas;
        }
    }

    /** The values of {@code expr} as a column formula over {@code source}, boxed, in row order. */
    protected static List<Object> formulaValues(final Table source, final String expr) {
        final Table result = source.update("R = " + expr);
        final ColumnSource<?> column = result.getColumnSource("R");
        final List<Object> values = new ArrayList<>();
        result.getRowSet().forAllRowKeys(k -> values.add(column.get(k)));
        return values;
    }

    /** The row positions of {@code source} kept by {@code predicate} as a {@link ConditionFilter}. */
    protected static List<Long> filterPositions(final Table source, final String predicate) {
        final Table kept = source.update("__Pos = ii").where(ConditionFilter.createConditionFilter(predicate));
        final ColumnSource<?> pos = kept.getColumnSource("__Pos");
        final List<Long> positions = new ArrayList<>();
        kept.getRowSet().forAllRowKeys(k -> positions.add(pos.getLong(k)));
        return positions;
    }

    /**
     * Asserts {@code expr} gives {@code expected} as a column formula, and the same values inside a
     * {@link ConditionFilter}. A {@code Boolean} expression is also checked as the predicate itself.
     */
    protected static void assertFormulaAndFilter(final Table source, final String expr, final Object... expected) {
        final List<Object> values = formulaValues(source, expr);
        assertEquals("formula " + expr, Arrays.asList(expected), values);

        final List<Long> all = new ArrayList<>();
        for (long i = 0; i < source.size(); i++) {
            all.add(i);
        }
        assertEquals("filter java.util.Objects.equals((" + expr + "), R)", all,
                filterPositions(source.update("R = " + expr), "java.util.Objects.equals((" + expr + "), R)"));

        if (values.stream().allMatch(v -> v == null || v instanceof Boolean)) {
            final List<Long> kept = new ArrayList<>();
            for (int i = 0; i < values.size(); i++) {
                if (Boolean.TRUE.equals(values.get(i))) {
                    kept.add((long) i);
                }
            }
            assertEquals("filter " + expr, kept, filterPositions(source, expr));
        }
    }

    /**
     * Asserts {@code expr} throws with a cause of {@code causeType}, both as a column formula and inside a
     * {@link ConditionFilter}. Returns the formula's exception.
     */
    protected static RuntimeException assertFormulaAndFilterThrow(final Table source, final String expr,
            final Class<? extends Throwable> causeType) {
        final RuntimeException formulaFailure = assertThrowsWithCause("formula " + expr, causeType,
                () -> formulaValues(source, expr));
        assertThrowsWithCause("filter " + expr, causeType,
                () -> filterPositions(source, "java.util.Objects.equals((" + expr + "), null)"));
        return formulaFailure;
    }

    private static RuntimeException assertThrowsWithCause(final String what, final Class<? extends Throwable> causeType,
            final Runnable action) {
        try {
            action.run();
        } catch (final RuntimeException e) {
            for (Throwable t = e; t != null; t = t.getCause()) {
                if (causeType.isInstance(t)) {
                    return e;
                }
            }
            throw new AssertionError(what + ": expected a " + causeType.getSimpleName() + " in the cause chain", e);
        }
        fail(what + ": expected a " + causeType.getSimpleName() + ", nothing thrown");
        return null;
    }
}
