//
// Copyright (c) 2016-2026 Deephaven Data Labs and Patent Pending
//
package io.deephaven.engine.bench.formula;

import io.deephaven.chunk.Chunk;
import io.deephaven.chunk.DoubleChunk;
import io.deephaven.chunk.IntChunk;
import io.deephaven.chunk.ObjectChunk;
import io.deephaven.chunk.WritableChunk;
import io.deephaven.chunk.WritableDoubleChunk;
import io.deephaven.chunk.WritableIntChunk;
import io.deephaven.chunk.WritableObjectChunk;
import io.deephaven.chunk.attributes.Values;
import io.deephaven.engine.table.impl.select.Formula;
import io.deephaven.engine.table.impl.select.formula.FormulaKernel;

import static io.deephaven.engine.table.impl.lang.QueryLanguageFunctionUtils.*;
import static io.deephaven.util.QueryConstants.NULL_DOUBLE;
import static io.deephaven.util.QueryConstants.NULL_INT;

/**
 * DH-24517 spike controls, hand-written and compiled by the build's javac.
 * <ul>
 * <li>C0: the expression written inline with explicit null checks; the floor for what the formula costs.</li>
 * <li>C1: javac's kernel shape (per-item method calling QLFU), as source.</li>
 * <li>C2: read every input, write the first; loop and call cost with no expression work.</li>
 * </ul>
 */
final class Controls {
    static final Formula.FillContext NO_CONTEXT = new Formula.FillContext() {};

    private Controls() {}

    static FormulaKernel c0(SpikeFormula f) {
        switch (f) {
            case F1:
                return new II_I() {
                    @Override
                    int apply(int a, int b) {
                        return a == NULL_INT || b == NULL_INT ? NULL_INT : a + b * 2;
                    }
                };
            case F2:
                return new DD_D() {
                    @Override
                    double apply(double x, double y) {
                        return x == NULL_DOUBLE || y == NULL_DOUBLE ? NULL_DOUBLE : x * 1.5 + y;
                    }
                };
            case F3:
                return new II_I() {
                    @Override
                    int apply(int a, int b) {
                        return a != NULL_INT && (b == NULL_INT || a > b) ? a : b;
                    }
                };
            case F4:
                return new D_D() {
                    @Override
                    double apply(double d) {
                        return d == NULL_DOUBLE ? NULL_DOUBLE : Math.abs(d) + Math.sqrt(d);
                    }
                };
            case F5:
                return new S_S() {
                    @Override
                    String apply(String s) {
                        return s + "_x";
                    }
                };
            case F6:
                return new IIDD_D() {
                    @Override
                    double apply(int a, int b, double x, double y) {
                        if (a == NULL_INT || b == NULL_INT || x == NULL_DOUBLE || y == NULL_DOUBLE) {
                            return NULL_DOUBLE;
                        }
                        return a * x + b * y - a * 2 + x / 3 + b * x - y * 1.5 + a + b * 3 - x * y + a * b + x - y
                                + a * 4 - b * 5 + x * 2.5 + y / 2;
                    }
                };
            default:
                throw new IllegalArgumentException(f.name());
        }
    }

    static FormulaKernel c1(SpikeFormula f) {
        switch (f) {
            case F1:
                return new II_I() {
                    @Override
                    int apply(int A, int B) {
                        return plus(A, multiply(B, 2));
                    }
                };
            case F2:
                return new DD_D() {
                    @Override
                    double apply(double X, double Y) {
                        return plus(multiply(X, 1.5), Y);
                    }
                };
            case F3:
                return new II_I() {
                    @Override
                    int apply(int A, int B) {
                        return greater(A, B) ? A : B;
                    }
                };
            case F4:
                return new D_D() {
                    @Override
                    double apply(double D) {
                        return plus(io.deephaven.function.Numeric.abs(D), Math.sqrt(D));
                    }
                };
            case F5:
                return new S_S() {
                    @Override
                    String apply(String S) {
                        return S + "_x";
                    }
                };
            case F6:
                return new IIDD_D() {
                    @Override
                    double apply(int A, int B, double X, double Y) {
                        return plus(plus(minus(plus(minus(plus(plus(minus(plus(plus(minus(plus(plus(minus(plus(
                                multiply(A, X), multiply(B, Y)), multiply(A, 2)), divide(X, 3)), multiply(B, X)),
                                multiply(Y, 1.5)), A), multiply(B, 3)), multiply(X, Y)), multiply(A, B)), X), Y),
                                multiply(A, 4)), multiply(B, 5)), multiply(X, 2.5)), divide(Y, 2));
                    }
                };
            default:
                throw new IllegalArgumentException(f.name());
        }
    }

    static FormulaKernel c2(SpikeFormula f) {
        switch (f) {
            case F1:
            case F3:
                return new II_I() {
                    @Override
                    int apply(int a, int b) {
                        return a;
                    }
                };
            case F2:
                return new DD_D() {
                    @Override
                    double apply(double x, double y) {
                        return x;
                    }
                };
            case F4:
                return new D_D() {
                    @Override
                    double apply(double d) {
                        return d;
                    }
                };
            case F5:
                return new S_S() {
                    @Override
                    String apply(String s) {
                        return s;
                    }
                };
            case F6:
                return new IIDD_D() {
                    @Override
                    double apply(int a, int b, double x, double y) {
                        return x;
                    }
                };
            default:
                throw new IllegalArgumentException(f.name());
        }
    }

    // Per-shape loops in javac's kernel shape. Each control is its own anonymous subclass, so each apply call site
    // sees one receiver class per kernel instance, as a generated class would.

    abstract static class II_I implements FormulaKernel {
        abstract int apply(int a, int b);

        @Override
        public Formula.FillContext makeFillContext(int capacity) {
            return NO_CONTEXT;
        }

        @Override
        public void applyFormulaChunk(Formula.FillContext context, WritableChunk<? super Values> destination,
                Chunk<? extends Values>[] sources) {
            final WritableIntChunk<? super Values> dest = destination.asWritableIntChunk();
            final IntChunk<? extends Values> a = sources[0].asIntChunk();
            final IntChunk<? extends Values> b = sources[1].asIntChunk();
            final int size = dest.size();
            for (int i = 0; i < size; ++i) {
                dest.set(i, apply(a.get(i), b.get(i)));
            }
        }
    }

    abstract static class DD_D implements FormulaKernel {
        abstract double apply(double a, double b);

        @Override
        public Formula.FillContext makeFillContext(int capacity) {
            return NO_CONTEXT;
        }

        @Override
        public void applyFormulaChunk(Formula.FillContext context, WritableChunk<? super Values> destination,
                Chunk<? extends Values>[] sources) {
            final WritableDoubleChunk<? super Values> dest = destination.asWritableDoubleChunk();
            final DoubleChunk<? extends Values> a = sources[0].asDoubleChunk();
            final DoubleChunk<? extends Values> b = sources[1].asDoubleChunk();
            final int size = dest.size();
            for (int i = 0; i < size; ++i) {
                dest.set(i, apply(a.get(i), b.get(i)));
            }
        }
    }

    abstract static class D_D implements FormulaKernel {
        abstract double apply(double a);

        @Override
        public Formula.FillContext makeFillContext(int capacity) {
            return NO_CONTEXT;
        }

        @Override
        public void applyFormulaChunk(Formula.FillContext context, WritableChunk<? super Values> destination,
                Chunk<? extends Values>[] sources) {
            final WritableDoubleChunk<? super Values> dest = destination.asWritableDoubleChunk();
            final DoubleChunk<? extends Values> a = sources[0].asDoubleChunk();
            final int size = dest.size();
            for (int i = 0; i < size; ++i) {
                dest.set(i, apply(a.get(i)));
            }
        }
    }

    abstract static class S_S implements FormulaKernel {
        abstract String apply(String a);

        @Override
        public Formula.FillContext makeFillContext(int capacity) {
            return NO_CONTEXT;
        }

        @Override
        public void applyFormulaChunk(Formula.FillContext context, WritableChunk<? super Values> destination,
                Chunk<? extends Values>[] sources) {
            final WritableObjectChunk<String, ? super Values> dest = destination.asWritableObjectChunk();
            final ObjectChunk<String, ? extends Values> a = sources[0].asObjectChunk();
            final int size = dest.size();
            for (int i = 0; i < size; ++i) {
                dest.set(i, apply(a.get(i)));
            }
        }
    }

    abstract static class IIDD_D implements FormulaKernel {
        abstract double apply(int a, int b, double x, double y);

        @Override
        public Formula.FillContext makeFillContext(int capacity) {
            return NO_CONTEXT;
        }

        @Override
        public void applyFormulaChunk(Formula.FillContext context, WritableChunk<? super Values> destination,
                Chunk<? extends Values>[] sources) {
            final WritableDoubleChunk<? super Values> dest = destination.asWritableDoubleChunk();
            final IntChunk<? extends Values> a = sources[0].asIntChunk();
            final IntChunk<? extends Values> b = sources[1].asIntChunk();
            final DoubleChunk<? extends Values> x = sources[2].asDoubleChunk();
            final DoubleChunk<? extends Values> y = sources[3].asDoubleChunk();
            final int size = dest.size();
            for (int i = 0; i < size; ++i) {
                dest.set(i, apply(a.get(i), b.get(i), x.get(i), y.get(i)));
            }
        }
    }
}
