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
import io.deephaven.engine.table.impl.select.Formula;
import io.deephaven.engine.table.impl.select.FormulaEvaluationException;
import io.deephaven.engine.table.impl.select.formula.FormulaKernel;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.StringConcatFactory;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.objectweb.asm.Opcodes.*;

/**
 * DH-24517 spike: generates FormulaKernel classes with ASM, in javac's kernel shape (typed chunks, a plain for loop).
 * What the loop body does per row depends on the mode.
 */
final class AsmKernels {
    enum Mode {
        /** javac's shape as bytecode: the loop calls a private per-item method holding the expression. */
        A1,
        /** The expression emitted inline in the loop; no per-item method. */
        A2,
        /** Per row, invokeExact on a static final MethodHandle set from SpikeSupport.take() in clinit. */
        M1,
        /** M1, but a hidden class whose clinit reads the handle with MethodHandles.classData. */
        M1H,
        /** One invokeExact per chunk on a static final MethodHandle that is the whole loop. */
        M2,
        /** Per row, invokeExact on an instance field; one class per shape, shared across formulas. */
        S
    }

    private static final AtomicInteger COUNTER = new AtomicInteger();
    private static final String PKG = "io/deephaven/engine/bench/formula/";
    private static final String MH = Type.getInternalName(MethodHandle.class);
    private static final String MH_DESC = Type.getDescriptor(MethodHandle.class);
    private static final Map<String, Class<?>> SHARED = new HashMap<>();

    private AsmKernels() {}

    static FormulaKernel create(SpikeFormula f, Mode mode) throws Exception {
        final Expr expr = f.expr();
        switch (mode) {
            case A1:
            case A2:
                return (FormulaKernel) defineNormal(generate(f, expr, mode, PKG + mode + "_" + f + "_" + next()))
                        .getDeclaredConstructor().newInstance();
            case M1: {
                final Class<?> c = loaderFor().define(generate(f, expr, mode, PKG + "M1_" + f + "_" + next()));
                SpikeSupport.stage(expr.toHandle(f.types));
                Class.forName(c.getName(), true, c.getClassLoader());
                return (FormulaKernel) c.getDeclaredConstructor().newInstance();
            }
            case M2: {
                final Class<?> c = loaderFor().define(generate(f, expr, mode, PKG + "M2_" + f + "_" + next()));
                SpikeSupport.stage(MhLoops.loop(f, expr));
                Class.forName(c.getName(), true, c.getClassLoader());
                return (FormulaKernel) c.getDeclaredConstructor().newInstance();
            }
            case M1H: {
                final byte[] bytes = generate(f, expr, mode, PKG + "M1H_" + f + "_" + next());
                final MethodHandles.Lookup hidden = MethodHandles.lookup()
                        .defineHiddenClassWithClassData(bytes, expr.toHandle(f.types), true);
                return (FormulaKernel) hidden.lookupClass().getDeclaredConstructor().newInstance();
            }
            case S: {
                final String key = shapeKey(f);
                Class<?> c;
                synchronized (SHARED) {
                    c = SHARED.get(key);
                    if (c == null) {
                        c = defineNormal(generate(f, expr, mode, PKG + "S_" + key + "_" + next()));
                        SHARED.put(key, c);
                    }
                }
                return (FormulaKernel) c.getDeclaredConstructor(MethodHandle.class)
                        .newInstance(expr.toHandle(f.types));
            }
            default:
                throw new IllegalArgumentException(mode.name());
        }
    }

    private static int next() {
        return COUNTER.incrementAndGet();
    }

    private static String shapeKey(SpikeFormula f) {
        final StringBuilder sb = new StringBuilder();
        for (final Class<?> t : f.types) {
            sb.append(Type.getDescriptor(t).charAt(0));
        }
        return sb.append('_').append(Type.getDescriptor(f.resultType()).charAt(0)).toString();
    }

    /** Each generated class gets its own loader, as javac's do in BatchClassLoader. */
    private static final class Loader extends ClassLoader {
        Loader() {
            super(AsmKernels.class.getClassLoader());
        }

        Class<?> define(byte[] bytes) {
            return defineClass(null, bytes, 0, bytes.length);
        }
    }

    private static Loader loaderFor() {
        return new Loader();
    }

    private static Class<?> defineNormal(byte[] bytes) {
        return loaderFor().define(bytes);
    }

    // ---- chunk type helpers

    static Class<?> chunkClass(Class<?> t) {
        return t == int.class ? IntChunk.class : t == double.class ? DoubleChunk.class : ObjectChunk.class;
    }

    static Class<?> writableChunkClass(Class<?> t) {
        return t == int.class ? WritableIntChunk.class
                : t == double.class ? WritableDoubleChunk.class : WritableObjectChunk.class;
    }

    private static String asChunk(Class<?> t) {
        return t == int.class ? "asIntChunk" : t == double.class ? "asDoubleChunk" : "asObjectChunk";
    }

    private static String asWritableChunk(Class<?> t) {
        return t == int.class ? "asWritableIntChunk"
                : t == double.class ? "asWritableDoubleChunk" : "asWritableObjectChunk";
    }

    /** Erased element type the chunk accessors use. */
    private static Class<?> erased(Class<?> t) {
        return t.isPrimitive() ? t : Object.class;
    }

    private static void invoke(MethodVisitor mv, Class<?> owner, String name, Class<?>... params) {
        final Method m;
        try {
            m = owner.getMethod(name, params);
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException(e);
        }
        final boolean itf = owner.isInterface();
        mv.visitMethodInsn(itf ? INVOKEINTERFACE : INVOKEVIRTUAL, Type.getInternalName(owner), name,
                Type.getMethodDescriptor(m), itf);
    }

    // ---- generation

    private static byte[] generate(SpikeFormula f, Expr expr, Mode mode, String name) {
        final ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES) {
            @Override
            protected String getCommonSuperClass(String type1, String type2) {
                return "java/lang/Object";
            }
        };
        cw.visit(V17, ACC_PUBLIC | ACC_FINAL | ACC_SUPER, name, null, "java/lang/Object",
                new String[] {Type.getInternalName(FormulaKernel.class)});

        final boolean staticHandle = mode == Mode.M1 || mode == Mode.M1H || mode == Mode.M2;
        if (staticHandle) {
            cw.visitField(ACC_PRIVATE | ACC_STATIC | ACC_FINAL, "MH", MH_DESC, null, null).visitEnd();
            final MethodVisitor mv = cw.visitMethod(ACC_STATIC, "<clinit>", "()V", null, null);
            mv.visitCode();
            if (mode == Mode.M1H) {
                mv.visitMethodInsn(INVOKESTATIC, "java/lang/invoke/MethodHandles", "lookup",
                        "()Ljava/lang/invoke/MethodHandles$Lookup;", false);
                mv.visitLdcInsn(ConstantDescsName.DEFAULT);
                mv.visitLdcInsn(Type.getType(MethodHandle.class));
                mv.visitMethodInsn(INVOKESTATIC, "java/lang/invoke/MethodHandles", "classData",
                        "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/Class;)Ljava/lang/Object;",
                        false);
                mv.visitTypeInsn(CHECKCAST, MH);
            } else {
                mv.visitMethodInsn(INVOKESTATIC, Type.getInternalName(SpikeSupport.class), "take",
                        "()" + MH_DESC, false);
            }
            mv.visitFieldInsn(PUTSTATIC, name, "MH", MH_DESC);
            mv.visitInsn(RETURN);
            mv.visitMaxs(0, 0);
            mv.visitEnd();
        }

        // constructor
        {
            final String desc = mode == Mode.S ? "(" + MH_DESC + ")V" : "()V";
            if (mode == Mode.S) {
                cw.visitField(ACC_PRIVATE | ACC_FINAL, "mh", MH_DESC, null, null).visitEnd();
            }
            final MethodVisitor mv = cw.visitMethod(ACC_PUBLIC, "<init>", desc, null, null);
            mv.visitCode();
            mv.visitVarInsn(ALOAD, 0);
            mv.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
            if (mode == Mode.S) {
                mv.visitVarInsn(ALOAD, 0);
                mv.visitVarInsn(ALOAD, 1);
                mv.visitFieldInsn(PUTFIELD, name, "mh", MH_DESC);
            }
            mv.visitInsn(RETURN);
            mv.visitMaxs(0, 0);
            mv.visitEnd();
        }

        // makeFillContext
        {
            final MethodVisitor mv = cw.visitMethod(ACC_PUBLIC, "makeFillContext",
                    "(I)" + Type.getDescriptor(Formula.FillContext.class), null, null);
            mv.visitCode();
            mv.visitFieldInsn(GETSTATIC, Type.getInternalName(SpikeSupport.class), "NO_CONTEXT",
                    Type.getDescriptor(Formula.FillContext.class));
            mv.visitInsn(ARETURN);
            mv.visitMaxs(0, 0);
            mv.visitEnd();
        }

        emitApplyFormulaChunk(cw, f, expr, mode, name);
        if (mode == Mode.A1) {
            emitPerItem(cw, f, expr, name);
        }
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static void emitApplyFormulaChunk(ClassWriter cw, SpikeFormula f, Expr expr, Mode mode, String name) {
        final MethodVisitor mv = cw.visitMethod(ACC_PUBLIC, "applyFormulaChunk",
                "(" + Type.getDescriptor(Formula.FillContext.class) + Type.getDescriptor(WritableChunk.class)
                        + Type.getDescriptor(Chunk[].class) + ")V",
                null, null);
        mv.visitCode();
        final Class<?> rt = expr.type();
        final Class<?>[] types = f.types;
        // locals: 0 this, 1 ctx, 2 dest, 3 sources, 4 typedDest, 5.. chunks, then size, i, then value locals
        final int typedDest = 4;
        mv.visitVarInsn(ALOAD, 2);
        invoke(mv, WritableChunk.class, asWritableChunk(rt));
        mv.visitVarInsn(ASTORE, typedDest);
        final int chunk0 = 5;
        for (int k = 0; k < types.length; ++k) {
            mv.visitVarInsn(ALOAD, 3);
            pushInt(mv, k);
            mv.visitInsn(AALOAD);
            invoke(mv, Chunk.class, asChunk(types[k]));
            mv.visitVarInsn(ASTORE, chunk0 + k);
        }
        final int size = chunk0 + types.length;
        final int i = size + 1;
        int nextLocal = i + 1;
        mv.visitVarInsn(ALOAD, typedDest);
        invoke(mv, writableChunkClass(rt), "size");
        mv.visitVarInsn(ISTORE, size);

        if (mode == Mode.M2) {
            mv.visitFieldInsn(GETSTATIC, name, "MH", MH_DESC);
            final StringBuilder desc = new StringBuilder("(");
            for (int k = 0; k < types.length; ++k) {
                mv.visitVarInsn(ALOAD, chunk0 + k);
                desc.append(Type.getDescriptor(chunkClass(types[k])));
            }
            mv.visitVarInsn(ALOAD, typedDest);
            mv.visitVarInsn(ILOAD, size);
            desc.append(Type.getDescriptor(writableChunkClass(rt))).append("I)V");
            mv.visitMethodInsn(INVOKEVIRTUAL, MH, "invokeExact", desc.toString(), false);
            mv.visitInsn(RETURN);
            mv.visitMaxs(0, 0);
            mv.visitEnd();
            return;
        }

        final Label tryStart = new Label();
        final Label tryEnd = new Label();
        final Label handler = new Label();
        final boolean wrapLoop = mode == Mode.A2 || mode == Mode.M1 || mode == Mode.M1H || mode == Mode.S;
        if (wrapLoop) {
            mv.visitTryCatchBlock(tryStart, tryEnd, handler, "java/lang/Throwable");
            mv.visitLabel(tryStart);
        }

        final Label loopTest = new Label();
        final Label loopBody = new Label();
        pushInt(mv, 0);
        mv.visitVarInsn(ISTORE, i);
        mv.visitJumpInsn(GOTO, loopTest);
        mv.visitLabel(loopBody);

        // dest.set(i, value)
        mv.visitVarInsn(ALOAD, typedDest);
        mv.visitVarInsn(ILOAD, i);

        // read each column value into a local, as javac passes them as per-item parameters
        final int[] valueLocal = new int[types.length];
        if (mode != Mode.A1) {
            for (int k = 0; k < types.length; ++k) {
                valueLocal[k] = nextLocal;
                loadChunkValue(mv, chunk0 + k, types[k], i);
                mv.visitVarInsn(Type.getType(types[k]).getOpcode(ISTORE), nextLocal);
                nextLocal += Type.getType(types[k]).getSize();
            }
        }

        switch (mode) {
            case A1: {
                mv.visitVarInsn(ALOAD, 0);
                for (int k = 0; k < types.length; ++k) {
                    loadChunkValue(mv, chunk0 + k, types[k], i);
                }
                mv.visitMethodInsn(INVOKESPECIAL, name, "applyFormulaPerItem", perItemDesc(types, rt), false);
                break;
            }
            case A2:
                emitExpr(mv, expr, valueLocal, types);
                break;
            case M1:
            case M1H:
            case S: {
                if (mode == Mode.S) {
                    mv.visitVarInsn(ALOAD, 0);
                    mv.visitFieldInsn(GETFIELD, name, "mh", MH_DESC);
                } else {
                    mv.visitFieldInsn(GETSTATIC, name, "MH", MH_DESC);
                }
                for (int k = 0; k < types.length; ++k) {
                    mv.visitVarInsn(Type.getType(types[k]).getOpcode(ILOAD), valueLocal[k]);
                }
                mv.visitMethodInsn(INVOKEVIRTUAL, MH, "invokeExact", perItemDesc(types, rt), false);
                break;
            }
            default:
                throw new IllegalStateException();
        }
        invoke(mv, writableChunkClass(rt), "set", int.class, erased(rt));

        mv.visitIincInsn(i, 1);
        mv.visitLabel(loopTest);
        mv.visitVarInsn(ILOAD, i);
        mv.visitVarInsn(ILOAD, size);
        mv.visitJumpInsn(IF_ICMPLT, loopBody);
        if (wrapLoop) {
            mv.visitLabel(tryEnd);
        }
        mv.visitInsn(RETURN);
        if (wrapLoop) {
            mv.visitLabel(handler);
            mv.visitVarInsn(ASTORE, nextLocal);
            emitThrowEvaluation(mv, f, nextLocal);
        }
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static void emitThrowEvaluation(MethodVisitor mv, SpikeFormula f, int causeLocal) {
        final String fee = Type.getInternalName(FormulaEvaluationException.class);
        mv.visitTypeInsn(NEW, fee);
        mv.visitInsn(DUP);
        mv.visitLdcInsn("In formula: " + f.text);
        mv.visitVarInsn(ALOAD, causeLocal);
        mv.visitMethodInsn(INVOKESPECIAL, fee, "<init>", "(Ljava/lang/String;Ljava/lang/Throwable;)V", false);
        mv.visitInsn(ATHROW);
    }

    private static void loadChunkValue(MethodVisitor mv, int chunkLocal, Class<?> t, int iLocal) {
        mv.visitVarInsn(ALOAD, chunkLocal);
        mv.visitVarInsn(ILOAD, iLocal);
        invoke(mv, chunkClass(t), "get", int.class);
        if (!t.isPrimitive()) {
            mv.visitTypeInsn(CHECKCAST, Type.getInternalName(t));
        }
    }

    private static String perItemDesc(Class<?>[] types, Class<?> rt) {
        final Type[] args = new Type[types.length];
        for (int k = 0; k < types.length; ++k) {
            args[k] = Type.getType(types[k]);
        }
        return Type.getMethodDescriptor(Type.getType(rt), args);
    }

    /** javac's per-item method: try { return expr; } catch (Exception e) { throw new FormulaEvaluationException }. */
    private static void emitPerItem(ClassWriter cw, SpikeFormula f, Expr expr, String name) {
        final Class<?>[] types = f.types;
        final MethodVisitor mv =
                cw.visitMethod(ACC_PRIVATE, "applyFormulaPerItem", perItemDesc(types, expr.type()), null, null);
        mv.visitCode();
        final int[] locals = new int[types.length];
        int next = 1;
        for (int k = 0; k < types.length; ++k) {
            locals[k] = next;
            next += Type.getType(types[k]).getSize();
        }
        final Label start = new Label();
        final Label end = new Label();
        final Label handler = new Label();
        mv.visitTryCatchBlock(start, end, handler, "java/lang/Exception");
        mv.visitLabel(start);
        emitExpr(mv, expr, locals, types);
        mv.visitLabel(end);
        mv.visitInsn(Type.getType(expr.type()).getOpcode(IRETURN));
        mv.visitLabel(handler);
        mv.visitVarInsn(ASTORE, next);
        emitThrowEvaluation(mv, f, next);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static void emitExpr(MethodVisitor mv, Expr e, int[] locals, Class<?>[] types) {
        if (e instanceof Expr.Col) {
            final Expr.Col c = (Expr.Col) e;
            mv.visitVarInsn(Type.getType(types[c.index]).getOpcode(ILOAD), locals[c.index]);
        } else if (e instanceof Expr.Lit) {
            final Expr.Lit l = (Expr.Lit) e;
            if (l.type == int.class) {
                pushInt(mv, (Integer) l.value);
            } else {
                mv.visitLdcInsn(l.value);
            }
        } else if (e instanceof Expr.Call) {
            final Expr.Call c = (Expr.Call) e;
            for (final Expr a : c.args) {
                emitExpr(mv, a, locals, types);
            }
            mv.visitMethodInsn(INVOKESTATIC, Type.getInternalName(c.method.getDeclaringClass()),
                    c.method.getName(), Type.getMethodDescriptor(c.method), false);
        } else if (e instanceof Expr.Ternary) {
            final Expr.Ternary t = (Expr.Ternary) e;
            final Label otherwise = new Label();
            final Label done = new Label();
            emitExpr(mv, t.cond, locals, types);
            mv.visitJumpInsn(IFEQ, otherwise);
            emitExpr(mv, t.a, locals, types);
            mv.visitJumpInsn(GOTO, done);
            mv.visitLabel(otherwise);
            emitExpr(mv, t.b, locals, types);
            mv.visitLabel(done);
        } else if (e instanceof Expr.Concat) {
            final Expr.Concat c = (Expr.Concat) e;
            emitExpr(mv, c.s, locals, types);
            final Handle bsm = new Handle(H_INVOKESTATIC, Type.getInternalName(StringConcatFactory.class),
                    "makeConcatWithConstants",
                    MethodType.methodType(java.lang.invoke.CallSite.class, MethodHandles.Lookup.class,
                            String.class, MethodType.class, String.class, Object[].class).toMethodDescriptorString(),
                    false);
            mv.visitInvokeDynamicInsn("makeConcatWithConstants", "(Ljava/lang/String;)Ljava/lang/String;", bsm,
                    c.recipe());
        } else {
            throw new IllegalArgumentException(e.getClass().getName());
        }
    }

    private static void pushInt(MethodVisitor mv, int v) {
        if (v >= -1 && v <= 5) {
            mv.visitInsn(ICONST_0 + v);
        } else if (v >= Byte.MIN_VALUE && v <= Byte.MAX_VALUE) {
            mv.visitIntInsn(BIPUSH, v);
        } else {
            mv.visitLdcInsn(v);
        }
    }

    /** ConstantDescs.DEFAULT_NAME ("_") without needing JDK 15 APIs at compile time. */
    private static final class ConstantDescsName {
        static final String DEFAULT = "_";
    }
}
