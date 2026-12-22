//
// Copyright (c) 2016-2026 Deephaven Data Labs and Patent Pending
//
package io.deephaven.engine.table.impl;

import com.github.javaparser.ast.expr.Expression;
import io.deephaven.api.filter.Filter;
import io.deephaven.base.Pair;
import io.deephaven.engine.table.Table;
import io.deephaven.engine.table.impl.filter.ExtractShiftedColumnDefinitions;
import io.deephaven.engine.table.impl.filter.TransformToFinalFormula;
import io.deephaven.engine.table.impl.lang.JavaExpressionParser;
import io.deephaven.engine.table.impl.lang.QueryLanguageParser;
import io.deephaven.engine.table.impl.lang.pass.ShiftedColumnRewriter;
import io.deephaven.engine.table.impl.perf.QueryPerformanceRecorder;
import io.deephaven.engine.table.impl.select.ConjunctiveFilter;
import io.deephaven.engine.table.impl.select.FormulaColumn;
import io.deephaven.engine.table.impl.select.ShiftedColumnDefinition;
import io.deephaven.engine.table.impl.select.WhereFilter;
import io.deephaven.engine.table.impl.select.analyzers.SelectAndViewAnalyzer;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

public class ShiftedColumnsFactory {

    public static final String SHIFTED_COL_PREFIX = "_Shifted";

    /**
     * Returns the formula with each shifted column read replaced by the shifted column's name; see
     * {@link ShiftedColumnRewriter}.
     *
     * @param formula to convert
     * @return the formula, after converting backticks and single equals, with the shifted column names
     */
    public static String convertToShiftedFormula(@NotNull String formula) {
        // Convert backticks *before* converting single equals!
        // Backticks must be converted first in order to properly identify single-equals signs within
        // String and char literals, which should *not* be converted.
        formula = QueryLanguageParser.convertBackticks(formula);
        formula = QueryLanguageParser.convertSingleEquals(formula);

        final Expression expression = JavaExpressionParser.parseExpression(formula);
        final Pair<String, Set<ShiftedColumnDefinition>> shifted = ShiftedColumnRewriter.rewrite(formula, expression);
        return shifted == null ? formula : shifted.getFirst();
    }

    /**
     * Performs {@link Table#where(Filter)} operation on interim table built using shifted columns. Returns result table
     * with only the original display columns.
     *
     * @param source input table
     * @param filters filters list; at least one of which has a constant array access expression
     * @return result table of expected where operation
     */
    public static Table where(
            @NotNull QueryTable source,
            @NotNull List<WhereFilter> filters) {
        String nuggetName = "shiftedWhere(" +
                filters.stream().map(Object::toString).collect(Collectors.joining(", ")) +
                ')';

        return QueryPerformanceRecorder.withNugget(nuggetName, source.sizeForInstrumentation(), () -> {
            final WhereFilter aggFilter = ConjunctiveFilter.of(filters.toArray(WhereFilter[]::new));
            final Set<ShiftedColumnDefinition> shifted = ExtractShiftedColumnDefinitions.of(aggFilter);

            final String[] columnsToDrop = shifted.stream()
                    .map(ShiftedColumnDefinition::getResultColumnName)
                    .toArray(String[]::new);

            final QueryTable withShifts = (QueryTable) ShiftedColumnOperation.addShiftedColumns(source, shifted);
            final WhereFilter finalFilter = TransformToFinalFormula.of(aggFilter);
            if (source.isRefreshing()) {
                // withShifts has the source's rows, so i, ii, k and column arrays left in the rewritten filter are as
                // safe as on the source; shifted columns modify rows but never move them
                finalFilter.init(withShifts.getDefinition());
                finalFilter.validateSafeForRefresh(source);
                // give withShifts the attributes update gives its shifted intermediate; a positive offset reads a
                // later row, so an append modifies it
                if (source.isAppendOnly() && shifted.stream().noneMatch(s -> s.getShiftAmount() > 0)) {
                    withShifts.setAttribute(Table.APPEND_ONLY_TABLE_ATTRIBUTE, true);
                }
                if (source.isBlink()) {
                    withShifts.setAttribute(Table.BLINK_TABLE_ATTRIBUTE, true);
                }
            }

            return withShifts
                    .whereSkippingRefreshValidation(finalFilter)
                    .dropColumns(columnsToDrop);
        });
    }

    /**
     * Returns new table that includes the columns from the source table plus additional column
     * resultColumnName=expression built using ShiftedColumnOperation.
     *
     * @param source the source table to use build the new ShiftedColumns table.
     * @param formulaColumn should be of type FormulaColumn
     * @return new table that includes the columns from the source table plus additional column
     *         "resultColumnName=expression" built using ShiftedColumnOperation.
     */
    public static Table getShiftedColumnsTable(
            @NotNull final Table source,
            @NotNull FormulaColumn formulaColumn,
            @NotNull SelectAndViewAnalyzer.UpdateFlavor updateFlavor) {
        String nuggetName = "getShiftedColumnsTable( " + formulaColumn + ", " + updateFlavor + ") ";
        return QueryPerformanceRecorder.withNugget(nuggetName, source.sizeForInstrumentation(), () -> {
            Table tableSoFar = source;
            final Set<ShiftedColumnDefinition> shiftedColumnDefinitions =
                    formulaColumn.getFormulaShiftedColumnDefinitions();

            final String[] columnsToDrop = shiftedColumnDefinitions.stream()
                    .map(ShiftedColumnDefinition::getResultColumnName)
                    .filter(name -> !name.equals(formulaColumn.getName()))
                    .toArray(String[]::new);

            // invoke SCO#addShiftedColumns with the shifted column definitions
            tableSoFar = ShiftedColumnOperation.addShiftedColumns(tableSoFar, shiftedColumnDefinitions);

            final String resultColFormula = formulaColumn.getName() + " = " + formulaColumn.getShiftedFormulaString();
            switch (updateFlavor) {
                case Select:
                case Update:
                    tableSoFar = tableSoFar.update(resultColFormula);
                    break;
                case View:
                case UpdateView:
                    tableSoFar = tableSoFar.updateView(resultColFormula);
                    break;
                case LazyUpdate:
                    tableSoFar = tableSoFar.lazyUpdate(resultColFormula);
            }
            return tableSoFar.dropColumns(columnsToDrop);
        });
    }
}
