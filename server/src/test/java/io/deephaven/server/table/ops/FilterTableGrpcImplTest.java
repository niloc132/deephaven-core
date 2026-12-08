//
// Copyright (c) 2016-2026 Deephaven Data Labs and Patent Pending
//
package io.deephaven.server.table.ops;

import io.deephaven.engine.table.Table;
import io.deephaven.engine.table.vectors.ColumnVectors;
import io.deephaven.engine.testutil.junit4.EngineCleanup;
import io.deephaven.engine.util.TableTools;
import io.deephaven.proto.backplane.grpc.CaseSensitivity;
import io.deephaven.proto.backplane.grpc.CompareCondition.CompareOperation;
import io.deephaven.proto.backplane.grpc.Condition;
import io.deephaven.proto.backplane.grpc.Value;
import io.deephaven.server.table.ops.filter.FilterFactory;
import io.deephaven.server.table.ops.filter.FilterPrinter;
import org.junit.Rule;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static io.deephaven.proto.backplane.grpc.CaseSensitivity.IGNORE_CASE;
import static io.deephaven.proto.backplane.grpc.CaseSensitivity.MATCH_CASE;
import static io.deephaven.proto.backplane.grpc.CompareCondition.CompareOperation.EQUALS;
import static io.deephaven.proto.backplane.grpc.CompareCondition.CompareOperation.NOT_EQUALS;
import static io.deephaven.server.table.ops.filter.FilterTestUtils.compare;
import static io.deephaven.server.table.ops.filter.FilterTestUtils.literal;
import static io.deephaven.server.table.ops.filter.FilterTestUtils.reference;
import static org.junit.Assert.assertTrue;

public class FilterTableGrpcImplTest {
    @Rule
    public final EngineCleanup framework = new EngineCleanup();

    @Test
    public void stringComparisonsKeepTheExpectedRows() {
        final Table source = TableTools.newTable(
                TableTools.intCol("I", 0, 1, 2, 3, 4, 5),
                TableTools.stringCol("S", "a", "b", null, "b", null, "B"),
                TableTools.stringCol("T", "A", "c", "b", null, null, "b"));

        final Value s = reference("S");
        final Value t = reference("T");
        final Value b = literal("b");

        final List<String> mismatches = new ArrayList<>();
        check(mismatches, source, EQUALS, MATCH_CASE, s, b, 1, 3);
        check(mismatches, source, NOT_EQUALS, MATCH_CASE, s, b, 0, 2, 4, 5);
        check(mismatches, source, EQUALS, MATCH_CASE, s, t, 4);
        check(mismatches, source, NOT_EQUALS, MATCH_CASE, s, t, 0, 1, 2, 3, 5);

        check(mismatches, source, EQUALS, IGNORE_CASE, s, b, 1, 3, 5);
        check(mismatches, source, NOT_EQUALS, IGNORE_CASE, s, b, 0, 2, 4);
        check(mismatches, source, EQUALS, IGNORE_CASE, b, s, 1, 3, 5);
        check(mismatches, source, NOT_EQUALS, IGNORE_CASE, b, s, 0, 2, 4);
        check(mismatches, source, EQUALS, IGNORE_CASE, s, t, 0, 4, 5);
        check(mismatches, source, NOT_EQUALS, IGNORE_CASE, s, t, 1, 2, 3);

        assertTrue(String.join("\n", mismatches), mismatches.isEmpty());
    }

    /**
     * Filters {@code source} the way {@link FilterTableGrpcImpl} does and records a mismatch if the kept {@code I}
     * values differ from {@code expected}.
     */
    private static void check(final List<String> mismatches, final Table source, final CompareOperation operation,
            final CaseSensitivity caseSensitivity, final Value lhs, final Value rhs, final int... expected) {
        final Condition condition = compare(operation, caseSensitivity, lhs, rhs);
        final Condition finished = FilterTableGrpcImpl.finishConditions(List.of(condition)).get(0);
        final Table result = source.where(FilterFactory.makeFilter(source.getDefinition(), finished));
        final int[] actual = ColumnVectors.ofInt(result, "I").toArray();
        if (!Arrays.equals(expected, actual)) {
            mismatches.add(FilterPrinter.print(condition) + " as " + FilterPrinter.print(finished)
                    + ": expected rows " + Arrays.toString(expected) + " but kept " + Arrays.toString(actual));
        }
    }
}
