//
// Copyright (c) 2016-2026 Deephaven Data Labs and Patent Pending
//
package io.deephaven.server.table.ops;

import io.deephaven.engine.util.TableTools;
import io.deephaven.proto.backplane.grpc.CaseSensitivity;
import io.deephaven.proto.backplane.grpc.CompareCondition.CompareOperation;
import io.deephaven.proto.backplane.grpc.Condition;
import io.deephaven.proto.backplane.grpc.ExportedTableCreationResponse;
import io.deephaven.proto.backplane.grpc.FilterTableRequest;
import io.deephaven.proto.backplane.grpc.TableReference;
import io.deephaven.proto.util.ExportTicketHelper;
import io.deephaven.server.table.ops.filter.FilterPrinter;
import io.grpc.Status.Code;
import io.grpc.StatusRuntimeException;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static io.deephaven.server.table.ops.filter.FilterTestUtils.and;
import static io.deephaven.server.table.ops.filter.FilterTestUtils.compare;
import static io.deephaven.server.table.ops.filter.FilterTestUtils.literal;
import static io.deephaven.server.table.ops.filter.FilterTestUtils.reference;
import static org.junit.Assert.assertTrue;

public class FilterTableGrpcTest extends GrpcTableOperationTestBase<FilterTableRequest> {
    private int nextExportId = 1;

    @Override
    public ExportedTableCreationResponse send(FilterTableRequest request) {
        return channel().tableBlocking().filter(request);
    }

    @Test
    public void caseInsensitiveOrderedComparisonsAreRejected() {
        final TableReference source = ref(TableTools.newTable(TableTools.stringCol("S", "a", "b", null, "B")));

        final List<String> mismatches = new ArrayList<>();
        for (final CompareOperation operation : new CompareOperation[] {
                CompareOperation.LESS_THAN,
                CompareOperation.LESS_THAN_OR_EQUAL,
                CompareOperation.GREATER_THAN,
                CompareOperation.GREATER_THAN_OR_EQUAL}) {
            final Condition ordered =
                    compare(operation, CaseSensitivity.IGNORE_CASE, reference("S"), literal("b"));
            checkRejected(mismatches, source, ordered, operation);
            checkRejected(mismatches, source,
                    and(ordered, compare(CompareOperation.EQUALS, reference("S"), literal("a"))), operation);
        }

        assertTrue(String.join("\n", mismatches), mismatches.isEmpty());
    }

    /**
     * Sends {@code filter} and records a mismatch unless it fails with INVALID_ARGUMENT naming {@code operation}.
     */
    private void checkRejected(final List<String> mismatches, final TableReference source, final Condition filter,
            final CompareOperation operation) {
        final FilterTableRequest request = FilterTableRequest.newBuilder()
                .setResultId(ExportTicketHelper.wrapExportIdInTicket(nextExportId++))
                .setSourceId(source)
                .addFilters(filter)
                .build();
        final String scenario = "ignore case " + operation + " in " + FilterPrinter.print(filter);
        final ExportedTableCreationResponse response;
        try {
            response = send(request);
        } catch (StatusRuntimeException e) {
            if (e.getStatus().getCode() != Code.INVALID_ARGUMENT
                    || e.getMessage() == null || !e.getMessage().contains(operation.name())) {
                mismatches.add(scenario + ": expected INVALID_ARGUMENT naming " + operation + " but got " + e);
            }
            return;
        }
        release(response);
        mismatches.add(scenario + ": expected INVALID_ARGUMENT but the filter succeeded");
    }
}
