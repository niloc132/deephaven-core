//
// Copyright (c) 2016-2026 Deephaven Data Labs and Patent Pending
//
package io.deephaven.engine.table.impl.select;

import io.deephaven.engine.table.ColumnSource;
import io.deephaven.engine.util.TableTools;
import io.deephaven.util.datastructures.SizeException;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import static org.junit.Assert.assertEquals;

/**
 * Pins {@code i} past {@code Integer.MAX_VALUE}: a formula throws {@code SizeException} from the first such row, while
 * a filter wraps the position to a negative {@code int} (javac). The new backend throws in filters too. {@code ii} is
 * correct everywhere.
 */
public class FormulaRowPositionOverflowTest extends FormulaBackendTestBase {

    private static final long MAX = Integer.MAX_VALUE;
    // Positions MAX + 1 .. MAX + 10 are past the int range.
    private static final long N = MAX + 11;
    private static final List<Long> PAST_MAX =
            LongStream.range(MAX + 1, N).boxed().collect(Collectors.toList());

    // emptyTable keys equal positions.
    private static List<Long> whereKeys(final String filter) {
        final List<Long> keys = new ArrayList<>();
        TableTools.emptyTable(N).where(filter).getRowSet().forAllRowKeys(keys::add);
        return keys;
    }

    private static Object viewAt(final String expr, final long position) {
        final ColumnSource<?> source = TableTools.emptyTable(N).view("R = " + expr).getColumnSource("R");
        return source.get(position);
    }

    @Test
    public void formulaIThrowsPastMax() {
        assertEquals(Integer.MAX_VALUE, viewAt("i", MAX));
        for (final long position : List.of(MAX + 1, N - 1)) {
            assertCause("i at " + position, failure(() -> viewAt("i", position)), SizeException.class,
                    "i usage cannot proceed without losing precision");
        }
    }

    @Test
    public void filterIPastMax() {
        if (backend == Backend.HANDLES) {
            assertCause("where i < 0", failure(() -> whereKeys("i < 0")), SizeException.class,
                    "i usage cannot proceed without losing precision");
        } else {
            assertEquals(PAST_MAX, whereKeys("i < 0"));
        }
    }

    @Test
    public void iiIsCorrect() {
        assertEquals(MAX + 1, viewAt("ii", MAX + 1));
        assertEquals(N - 1, viewAt("ii", N - 1));
        assertEquals(PAST_MAX, whereKeys("ii > 2147483647L"));
    }

    private static RuntimeException failure(final Runnable action) {
        try {
            action.run();
        } catch (final RuntimeException e) {
            return e;
        }
        throw new AssertionError("nothing thrown");
    }
}
