//
// Copyright (c) 2016-2026 Deephaven Data Labs and Patent Pending
//
package io.deephaven.engine.bench.formula;

import static io.deephaven.engine.bench.formula.Expr.call;
import static io.deephaven.engine.bench.formula.Expr.col;
import static io.deephaven.engine.bench.formula.Expr.concat;
import static io.deephaven.engine.bench.formula.Expr.lit;
import static io.deephaven.engine.bench.formula.Expr.ternary;

/** DH-24517 spike: the first batch of formulas. Each tree mirrors javac's kernel for the same text. */
public enum SpikeFormula {
    F1("A + B * 2", new String[] {"A", "B"}, new Class<?>[] {int.class, int.class}) {
        @Override
        Expr expr() {
            return call("plus", col(0, int.class), call("multiply", col(1, int.class), lit(2, int.class)));
        }
    },
    F2("X * 1.5 + Y", new String[] {"X", "Y"}, new Class<?>[] {double.class, double.class}) {
        @Override
        Expr expr() {
            return call("plus", call("multiply", col(0, double.class), lit(1.5, double.class)),
                    col(1, double.class));
        }
    },
    F3("A > B ? A : B", new String[] {"A", "B"}, new Class<?>[] {int.class, int.class}) {
        @Override
        Expr expr() {
            return ternary(call("greater", col(0, int.class), col(1, int.class)), col(0, int.class),
                    col(1, int.class));
        }
    },
    F4("abs(D) + Math.sqrt(D)", new String[] {"D"}, new Class<?>[] {double.class}) {
        @Override
        Expr expr() {
            return call("plus", call("abs", col(0, double.class)), call(Math.class, "sqrt", col(0, double.class)));
        }
    },
    F5("S + `_x`", new String[] {"S"}, new Class<?>[] {String.class}) {
        @Override
        Expr expr() {
            return concat(col(0, String.class), "_x");
        }
    },
    /** 16 terms, left-folded by javac's parser into nested plus/minus calls; probes inlining depth. */
    F6(f6Text(), new String[] {"A", "B", "X", "Y"},
            new Class<?>[] {int.class, int.class, double.class, double.class}) {
        @Override
        Expr expr() {
            return f6Terms(call("multiply", col(0, int.class), col(2, double.class)));
        }
    },
    /**
     * F6's 16 terms four times over (64 terms, 115 QLFU calls), one left-folded chain: probes whether a much larger
     * handle tree still inlines. Not in the pollution set, so the other formulas run as in earlier batches; no
     * controls.
     */
    F7(f6Text() + " + " + f6Text() + " + " + f6Text() + " + " + f6Text(), new String[] {"A", "B", "X", "Y"},
            new Class<?>[] {int.class, int.class, double.class, double.class}) {
        @Override
        Expr expr() {
            Expr e = f6Terms(call("multiply", col(0, int.class), col(2, double.class)));
            for (int rep = 1; rep < 4; ++rep) {
                e = f6Terms(call("plus", e, call("multiply", col(0, int.class), col(2, double.class))));
            }
            return e;
        }
    };

    private static String f6Text() {
        return "A * X + B * Y - A * 2 + X / 3 + B * X - Y * 1.5 + A + B * 3 - X * Y + A * B + X - Y + A * 4 - B * 5"
                + " + X * 2.5 + Y / 2";
    }

    /** F6's terms after the first (A * X), applied to {@code e}, as javac's parser left-folds them. */
    private static Expr f6Terms(Expr e) {
        final Expr a = col(0, int.class);
        final Expr b = col(1, int.class);
        final Expr x = col(2, double.class);
        final Expr y = col(3, double.class);
        e = call("plus", e, call("multiply", b, y));
        e = call("minus", e, call("multiply", a, lit(2, int.class)));
        e = call("plus", e, call("divide", x, lit(3, int.class)));
        e = call("plus", e, call("multiply", b, x));
        e = call("minus", e, call("multiply", y, lit(1.5, double.class)));
        e = call("plus", e, a);
        e = call("plus", e, call("multiply", b, lit(3, int.class)));
        e = call("minus", e, call("multiply", x, y));
        e = call("plus", e, call("multiply", a, b));
        e = call("plus", e, x);
        e = call("minus", e, y);
        e = call("plus", e, call("multiply", a, lit(4, int.class)));
        e = call("minus", e, call("multiply", b, lit(5, int.class)));
        e = call("plus", e, call("multiply", x, lit(2.5, double.class)));
        e = call("plus", e, call("divide", y, lit(2, int.class)));
        return e;
    }

    /** Formulas run first through the same variant when {@code pollute} is set. */
    boolean inPollutionSet() {
        return this != F7;
    }

    final String text;
    final String[] columns;
    final Class<?>[] types;

    SpikeFormula(String text, String[] columns, Class<?>[] types) {
        this.text = text;
        this.columns = columns;
        this.types = types;
    }

    abstract Expr expr();

    Class<?> resultType() {
        return expr().type();
    }
}
