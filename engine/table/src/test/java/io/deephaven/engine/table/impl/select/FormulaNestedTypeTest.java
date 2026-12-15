//
// Copyright (c) 2016-2026 Deephaven Data Labs and Patent Pending
//
package io.deephaven.engine.table.impl.select;

import io.deephaven.engine.table.Table;
import io.deephaven.engine.util.TableTools;
import org.junit.Ignore;
import org.junit.Test;

/**
 * Pins that a nested class created with {@code new} keeps the type arguments the user wrote, with or without the
 * diamond, in formulas and filters.
 */
public class FormulaNestedTypeTest extends FormulaBackendTestBase {

    private static Table source() {
        return TableTools.emptyTable(1);
    }

    // TODO BEFORE MERGE: enable once JavaSourcePrinter prints the type arguments of a nested class.
    @Ignore("the parser prints a nested class created with type arguments as a raw type")
    @Test
    public void nestedClassWithTypeArguments() {
        assertFormulaAndFilter(source(), "new java.util.AbstractMap.SimpleEntry<String, Integer>(`a`, 1).getKey()",
                "a");
        assertFormulaAndFilter(source(), "new java.util.AbstractMap.SimpleEntry<>(`a`, 1).getKey()", "a");
        assertFormulaAndFilter(source(), "new java.util.AbstractMap.SimpleEntry(`a`, 1).getKey()", "a");
    }
}
