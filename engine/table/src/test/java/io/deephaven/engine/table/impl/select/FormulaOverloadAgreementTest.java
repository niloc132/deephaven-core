//
// Copyright (c) 2016-2026 Deephaven Data Labs and Patent Pending
//
package io.deephaven.engine.table.impl.select;

import io.deephaven.UncheckedDeephavenException;
import io.deephaven.engine.context.ExecutionContext;
import io.deephaven.engine.context.QueryScope;
import io.deephaven.engine.table.Table;
import io.deephaven.engine.util.TableTools;
import org.junit.Before;
import org.junit.Test;

import java.util.List;

import static io.deephaven.engine.util.TableTools.intCol;
import static org.junit.Assert.assertEquals;

/**
 * Pins that the type the parser gives a float literal or an overloaded call matches what runs, in formulas and in
 * filters. Each overload adds its own constant, so the value shows which one ran and the column type shows which one
 * the parser chose. Where they disagree today the new backend must do what javac would do with the source.
 */
public class FormulaOverloadAgreementTest extends FormulaBackendTestBase {

    public static class Ov {
        public static float fd(final float x) {
            return 300 + x;
        }

        public static double fd(final double x) {
            return 400 + x;
        }

        public static long lo(final long x) {
            return 200 + x;
        }

        public static String lo(final Object x) {
            return "Object:" + x.getClass().getSimpleName();
        }

        public static int pi(final int x) {
            return 100 + x;
        }

        public static String pi(final Object x) {
            return "Object:" + x.getClass().getSimpleName();
        }

        public static float fo(final float x) {
            return 300 + x;
        }

        public static String fo(final Object x) {
            return "Object:" + x.getClass().getSimpleName();
        }
    }

    // The parser ranks li(long) and li(Integer) as a tie for an int argument and takes the first one reflection
    // lists, so both declaration orders are tested.
    public static class LongFirst {
        public static long li(final long x) {
            return 200 + x;
        }

        public static String li(final Integer x) {
            return "Integer:" + x;
        }
    }

    public static class IntegerFirst {
        public static String li(final Integer x) {
            return "Integer:" + x;
        }

        public static long li(final long x) {
            return 200 + x;
        }
    }

    @Before
    public void setUpOverloads() {
        ExecutionContext.getContext().getQueryLibrary().importClass(Ov.class);
        ExecutionContext.getContext().getQueryLibrary().importClass(LongFirst.class);
        ExecutionContext.getContext().getQueryLibrary().importClass(IntegerFirst.class);
        QueryScope.addParam("bi", Integer.valueOf(1));
        QueryScope.addParam("bl", Long.valueOf(1L));
        QueryScope.addParam("bf", Float.valueOf(1f));
        QueryScope.addParam("bd", Double.valueOf(1.0));
    }

    /** One row, X = 1. */
    private static Table source() {
        return TableTools.newTable(intCol("X", 1));
    }

    /** {@code expr} has column type {@code type} and value {@code expected}, and a filter computes the same value. */
    private static void assertAgree(final String expr, final Class<?> type, final Object expected) {
        try {
            assertEquals("type of " + expr, type, formulaType(source(), expr));
            assertFormulaAndFilter(source(), expr, expected);
        } catch (final RuntimeException e) {
            throw new AssertionError(expr + " threw", e);
        }
    }

    @Test
    public void floatLiterals() {
        assertAgree("1.0F", float.class, 1.0f);
        assertAgree("1.0f", float.class, 1.0f);
        assertAgree("-1.0f", float.class, -1.0f);
        assertAgree("1.0f + 1", float.class, 2.0f);
        assertAgree("1.0f + 1L", float.class, 2.0f);
        assertAgree("1.0f * 2.0f", float.class, 2.0f);
        assertAgree("1.0f * 2.0", double.class, 2.0);
        // Deephaven's divide returns double for any numeric operands
        assertAgree("1.0F / 3", double.class, 1.0 / 3);
    }

    @Test
    public void floatOrDoubleOverload() {
        assertAgree("Ov.fd(1.0f)", float.class, 301.0f);
        assertAgree("Ov.fd(1.0f + 1L)", float.class, 302.0f);
        assertAgree("Ov.fd(X)", float.class, 301.0f);
        assertAgree("Ov.fd(bf)", float.class, 301.0f);
        assertAgree("Ov.fd(1.0)", double.class, 401.0);
        assertAgree("Ov.fd(1.0f * 2.0)", double.class, 402.0);
        assertAgree("Ov.fd(bd)", double.class, 401.0);
    }

    // The parser unboxes a boxed argument for a primitive overload and javac then binds that overload. Javac alone
    // would pick the Object overload for lo(bi), pi(bi) and fo(bf). Probably deliberate, since scope values arrive
    // boxed from Python and Groovy; every backend keeps it.
    @Test
    public void boxedArgumentPrefersPrimitiveOverObject() {
        assertAgree("Ov.lo(bi)", long.class, 201L);
        assertAgree("Ov.lo(bl)", long.class, 201L);
        assertAgree("Ov.lo(X)", long.class, 201L);
        assertAgree("Ov.pi(bi)", int.class, 101);
        assertAgree("Ov.fo(bf)", float.class, 301.0f);
        assertAgree("Ov.pi(bl)", String.class, "Object:Long");
        assertAgree("Ov.fo(bd)", String.class, "Object:Double");
    }

    // Javac widens an int argument to long before it boxes it, so li(X) binds li(long). Today a formula gets that only
    // when reflection lists li(long) first, and otherwise fails to compile; the filter always runs li(long).
    @Test
    public void intArgumentWidensBeforeBoxing() {
        for (final String expr : List.of("LongFirst.li(X)", "IntegerFirst.li(X)")) {
            if (backend == Backend.HANDLES) {
                assertAgree(expr, long.class, 201L);
                continue;
            }
            try {
                assertEquals(expr, List.of(201L), formulaValues(source(), expr));
            } catch (final RuntimeException failure) {
                assertCause("formula " + expr, failure, UncheckedDeephavenException.class,
                        "incompatible types: long cannot be converted to java.lang.String");
            }
            assertEquals(expr, List.of(0L), filterPositions(source(), "java.util.Objects.equals(" + expr + ", 201L)"));
        }
    }

    // Javac binds li(Integer) for an Integer argument. Today the formula does, but the filter runs li(long).
    @Test
    public void boxedArgumentMatchesItsBox() {
        for (final String expr : List.of("LongFirst.li(bi)", "IntegerFirst.li(bi)")) {
            if (backend == Backend.HANDLES) {
                assertAgree(expr, String.class, "Integer:1");
            } else {
                assertEquals(expr, List.of("Integer:1"), formulaValues(source(), expr));
                assertEquals(expr, List.of(0L),
                        filterPositions(source(), "java.util.Objects.equals(" + expr + ", 201L)"));
            }
        }
    }
}
