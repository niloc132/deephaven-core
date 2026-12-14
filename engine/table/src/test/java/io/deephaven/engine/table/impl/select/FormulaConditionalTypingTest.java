//
// Copyright (c) 2016-2026 Deephaven Data Labs and Patent Pending
//
package io.deephaven.engine.table.impl.select;

import io.deephaven.UncheckedDeephavenException;
import io.deephaven.engine.context.QueryScope;
import io.deephaven.engine.table.Table;
import io.deephaven.engine.table.impl.lang.QueryLanguageParser;
import io.deephaven.engine.util.TableTools;
import org.junit.Assume;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static io.deephaven.engine.util.TableTools.byteCol;
import static io.deephaven.engine.util.TableTools.charCol;
import static io.deephaven.engine.util.TableTools.intCol;
import static io.deephaven.engine.util.TableTools.shortCol;
import static io.deephaven.util.QueryConstants.NULL_BYTE;
import static io.deephaven.util.QueryConstants.NULL_CHAR;
import static io.deephaven.util.QueryConstants.NULL_INT;
import static io.deephaven.util.QueryConstants.NULL_SHORT;
import static org.junit.Assert.assertEquals;

/**
 * Pins how a conditional mixing {@code char} and {@code int} is typed today. The column takes the parser's wider type
 * ({@code int}) where the JLS says {@code char}, while overloads, concatenation and uninferred generics see the JLS
 * type. Every backend must match until the legacy type can be turned off safely.
 */
public class FormulaConditionalTypingTest extends FormulaBackendTestBase {

    // Row 0 takes the else branch, row 1 the then branch.
    private static Table source() {
        return TableTools.newTable(intCol("X", 1, 2));
    }

    private static void assertColumn(final String expr, final Class<?> type, final Object... values) {
        assertEquals("type of " + expr, type, formulaType(source(), expr));
        assertEquals("formula " + expr, Arrays.asList(values), formulaValues(source(), expr));
    }

    // The column is int where the JLS type is char or byte; numeric comparison in a filter agrees.
    @Test
    public void legacyWiderType() {
        assertColumn("X > 1 ? 'a' : 1", int.class, 1, 97);
        assertColumn("X > 1 ? (byte) 1 : 1", int.class, 1, 1);
        assertEquals(List.of(1L), filterPositions(source(), "(X > 1 ? 'a' : 1) == 97"));
        assertEquals(List.of(0L, 1L), filterPositions(source(), "(X > 1 ? (byte) 1 : 1) == 1"));
    }

    @Test
    public void incompatibleBranchesRejected() {
        for (final String expr : List.of("X > 1 ? (short) 1 : 'a'", "X > 1 ? 1 : `a`")) {
            assertIncompatible("formula " + expr, formulaFailure(source(), expr));
            final String predicate = "java.util.Objects.equals((" + expr + "), null)";
            assertIncompatible("filter " + predicate, filterFailure(source(), predicate));
        }
    }

    // Where the parser's rule and the JLS give the same type.
    @Test
    public void agreeingTypes() {
        assertColumn("X > 1 ? 'a' : 70000", int.class, 70000, 97);
        assertColumn("X > 1 ? 'a' : X", int.class, 1, 97);
        assertColumn("X > 1 ? 1 : 2L", long.class, 2L, 1L);
        assertColumn("X > 1 ? 1 : 2.0", double.class, 2.0, 1.0);
        assertColumn("X > 1 ? 'a' : (char) 1", char.class, (char) 1, 'a');
        assertColumn("X > 1 ? 1 : null", int.class, null, 1);
        for (final String expr : List.of("X > 1 ? 'a' : 70000", "X > 1 ? 1 : 2L", "X > 1 ? 1 : 2.0",
                "X > 1 ? 'a' : (char) 1")) {
            assertFormulaAndFilter(source(), expr, formulaValues(source(), expr).toArray());
        }
    }

    // Overloads and concatenation bind the JLS char type.
    @Test
    public void overloadsSeeChar() {
        for (final String expr : List.of("String.valueOf(X > 1 ? 'a' : 1)", "(X > 1 ? 'a' : 1) + ``",
                "Character.toString(X > 1 ? 'a' : 1)", "java.util.Objects.toString(X > 1 ? 'a' : 1)")) {
            assertFormulaAndFilter(source(), expr, "\u0001", "a");
        }
    }

    // A generic return the parser infers from its argument carries the legacy int type; one it does not infer is
    // Object holding the JLS Character.
    @Test
    public void genericReturns() {
        assertColumn("java.util.Objects.requireNonNull(X > 1 ? 'a' : 1)", int.class, 1, 97);
        assertColumn("java.util.Objects.requireNonNullElse(X > 1 ? 'a' : 1, 'b')", int.class, 1, 97);
        assertColumn("java.util.Objects.requireNonNull(X > 1 ? (byte) 1 : 1)", int.class, 1, 1);
        assertColumn("java.util.Optional.of(X > 1 ? 'a' : 1).get()", Object.class, (char) 1, 'a');
        assertColumn("java.util.List.of(X > 1 ? 'a' : 1).get(0)", Object.class, (char) 1, 'a');
        assertEquals(List.of(1L),
                filterPositions(source(), "java.util.Optional.of(X > 1 ? 'a' : 1).get().equals('a')"));
        assertColumn("java.util.Objects.requireNonNull(X > 1 ? 'a' : 1) + 1", int.class, 2, 98);
    }

    // The parser picks eq(int, int) from the legacy type; javac sees a Character and finds eq(Object, Object) too.
    // The new backend's result is not decided yet.
    @Test
    public void legacyGenericIntoEqualityDoesNotCompile() {
        Assume.assumeTrue("not decided for the new backend", backend != Backend.HANDLES);
        assertFormulaAndFilterThrow(source(), "java.util.Objects.requireNonNull(X > 1 ? 'a' : 1) == 97",
                UncheckedDeephavenException.class, "Compilation failed");
    }

    // The column takes the parser's wider type, filled by plain Java widening of javac's narrower one, so a null
    // short, byte or char in a branch becomes an ordinary int; inside a filter the value keeps javac's type and stays
    // null. With a long branch both paths widen plainly and lose the null. The new backend's result is not decided.
    @Test
    public void conditionalWideningLosesNull() {
        Assume.assumeTrue("not decided for the new backend", backend != Backend.HANDLES);
        QueryScope.addParam("bns", Short.valueOf(NULL_SHORT));
        // row 1 holds each type's null
        final Table nulls = TableTools.newTable(shortCol("S", (short) 1, NULL_SHORT), byteCol("B", (byte) 1, NULL_BYTE),
                charCol("C", 'a', NULL_CHAR), intCol("I", 1, NULL_INT));
        assertEquals(Arrays.asList(1, -32768), formulaValues(nulls, "true ? S : 0"));
        assertEquals(Arrays.asList(1, -128), formulaValues(nulls, "true ? B : 0"));
        assertEquals(Arrays.asList(97, 65535), formulaValues(nulls, "true ? C : 0"));
        assertEquals(Arrays.asList(-32768, -32768), formulaValues(nulls, "true ? bns : 0"));
        for (final String expr : List.of("true ? S : 0", "true ? B : 0", "true ? C : 0")) {
            assertEquals("formula isNull(" + expr + ")", Arrays.asList(false, true),
                    formulaValues(nulls, "isNull(" + expr + ")"));
            assertEquals("filter isNull(" + expr + ")", List.of(1L), filterPositions(nulls, "isNull(" + expr + ")"));
        }
        assertEquals(Arrays.asList(1L, -32768L), formulaValues(nulls, "true ? S : 0L"));
        assertEquals(Arrays.asList(1L, -2147483648L), formulaValues(nulls, "true ? I : 0L"));
        assertEquals(List.of(), filterPositions(nulls, "isNull(true ? S : 0L)"));
        assertEquals(List.of(), filterPositions(nulls, "isNull(true ? I : 0L)"));
    }

    private static void assertIncompatible(final String what, final Throwable failure) {
        assertCause(what, failure, QueryLanguageParser.QueryLanguageParseException.class,
                "Incompatible types in condition operation not supported");
    }
}
