//
// Copyright (c) 2016-2026 Deephaven Data Labs and Patent Pending
//
package io.deephaven.engine.table.impl.lang;

import org.junit.Ignore;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import static org.junit.Assert.assertTrue;

/**
 * Pins that parse time grows polynomially, not exponentially, with nesting depth. Compares depth 14 with depth 10:
 * linear growth gives about 1.4 times, quadratic about 2, and doubling per level 16.
 */
public class TestQueryLanguageParserNestingCost {

    private static final int SHALLOW = 10;
    private static final int DEEP = 14;
    private static final double MAX_GROWTH = 4;

    private static String nest(final UnaryOperator<String> wrap, final int depth) {
        String expression = "X";
        for (int d = 0; d < depth; d++) {
            expression = wrap.apply(expression);
        }
        return expression;
    }

    // Best of three, after one warm-up parse.
    private static long parseNanos(final String expression) throws Exception {
        long best = Long.MAX_VALUE;
        for (int run = 0; run < 4; run++) {
            final long start = System.nanoTime();
            new QueryLanguageParser(expression, List.of(Math.class.getPackage()), List.of(Math.class),
                    List.of(QueryLanguageFunctionUtils.class), Map.of("X", int.class), Map.of());
            final long elapsed = System.nanoTime() - start;
            if (run > 0) {
                best = Math.min(best, elapsed);
            }
        }
        return best;
    }

    // TODO BEFORE MERGE: enable once each node is typed once; today a call types its arguments and then prints them,
    // and a unary minus types its operand and then visits the negate() call that replaced it, so each level doubles.
    @Ignore("parse time doubles with each level of nested calls or unary minus")
    @Test
    public void parseTimeIsNotExponentialInNesting() throws Exception {
        final Map<String, UnaryOperator<String>> shapes = Map.of(
                "unary minus", e -> "-(" + e + ")",
                "method call", e -> "Math.abs(" + e + ")",
                "binary operator", e -> "(X + " + e + ")",
                "cast", e -> "(int) (" + e + ")",
                "conditional", e -> "(X > 0 ? " + e + " : X)");
        final List<String> exponential = new ArrayList<>();
        for (final Map.Entry<String, UnaryOperator<String>> shape : shapes.entrySet()) {
            final long shallow = parseNanos(nest(shape.getValue(), SHALLOW));
            final long deep = parseNanos(nest(shape.getValue(), DEEP));
            final double growth = (double) deep / shallow;
            if (growth > MAX_GROWTH) {
                exponential.add(String.format("%s: depth %d took %.1f ms, depth %d took %.1f ms (%.1f times)",
                        shape.getKey(), SHALLOW, shallow / 1e6, DEEP, deep / 1e6, growth));
            }
        }
        assertTrue("parse time grows more than " + MAX_GROWTH + " times from depth " + SHALLOW + " to " + DEEP + ":\n"
                + String.join("\n", exponential), exponential.isEmpty());
    }
}
