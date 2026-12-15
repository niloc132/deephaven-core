//
// Copyright (c) 2016-2026 Deephaven Data Labs and Patent Pending
//
package io.deephaven.engine.table.impl.lang.pass;

import com.github.javaparser.ast.DataKey;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.expr.CastExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.IntegerLiteralExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.ast.type.PrimitiveType;
import com.github.javaparser.ast.type.Type;
import io.deephaven.engine.table.impl.lang.QueryLanguageParser;
import io.deephaven.util.type.TypeUtils;
import org.jpy.PyObject;

import java.lang.reflect.Array;

/**
 * Gives expressions their static types, bottom-up over the tree as the user wrote it, without rewriting anything. Names
 * must already carry a {@link NameResolver#BINDING}. A node this pass does not cover yet, or whose children are not all
 * typed, gets no type; a node it covers but cannot type gets a {@link #FAILURE} instead, and the pass carries on. The
 * null literal's type is {@code QueryLanguageParser.NULL_CLASS}.
 */
public final class TypeAttributor {

    /** A node's static type. */
    public static final DataKey<Class<?>> TYPE = new DataKey<>() {};

    /** Why a covered node could not be typed. */
    public static final DataKey<String> FAILURE = new DataKey<>() {};

    private final ClassLookup classLookup;
    private final OverloadResolver overloadResolver;

    /**
     * @param classLookup finds classes named in types
     * @param overloadResolver chooses the functions the language's casts and operators become; give it a callback that
     *        does nothing, since the parser records the variables it uses
     */
    public TypeAttributor(final ClassLookup classLookup, final OverloadResolver overloadResolver) {
        this.classLookup = classLookup;
        this.overloadResolver = overloadResolver;
    }

    /** Records a {@link #TYPE} or {@link #FAILURE} on every node under {@code root} this pass covers. */
    public void attribute(final Node root) {
        for (final Node child : root.getChildNodes()) {
            attribute(child);
        }
        if (root instanceof Expression) {
            type((Expression) root);
        } else if (root instanceof Type) {
            typeTypeName((Type) root);
        }
    }

    // The class a type names. Type arguments are not resolved; the parser does not use them.
    private void typeTypeName(final Type n) {
        if (n.isPrimitiveType()) {
            n.setData(TYPE, primitiveClass(n.asPrimitiveType()));
        } else if (n.isArrayType()) {
            final Type element = n.asArrayType().getElementType();
            if (element.containsData(TYPE)) {
                Class<?> type = element.getData(TYPE);
                for (int i = 0; i < n.asArrayType().getArrayLevel(); i++) {
                    type = Array.newInstance(type, 0).getClass();
                }
                n.setData(TYPE, type);
            } else if (element.containsData(FAILURE)) {
                n.setData(FAILURE, element.getData(FAILURE));
            }
        } else if (n.isClassOrInterfaceType()) {
            typeClassName(n.asClassOrInterfaceType());
        }
    }

    // As the parser: the whole name as a class, else the last segment as a class nested in the scope.
    private void typeClassName(final ClassOrInterfaceType n) {
        final ClassOrInterfaceType scope = n.getScope().orElse(null);
        final String className = n.getNameAsString();
        try {
            final Class<?> found = classLookup.findClass((scope != null ? scope + "." : "") + className);
            if (found != null) {
                n.setData(TYPE, found);
                return;
            }
        } catch (RuntimeException e) {
            n.setData(FAILURE, e.getMessage());
            return;
        }
        if (scope != null) {
            if (scope.containsData(FAILURE)) {
                n.setData(FAILURE, scope.getData(FAILURE));
                return;
            }
            if (scope.containsData(TYPE)) {
                final Class<?> nested = classLookup.findNestedClass(scope.getData(TYPE), className);
                if (nested != null) {
                    n.setData(TYPE, nested);
                    return;
                }
            }
        }
        n.setData(FAILURE, "Cannot find class : " + className);
    }

    private static Class<?> primitiveClass(final PrimitiveType n) {
        switch (n.getType()) {
            case BOOLEAN:
                return boolean.class;
            case BYTE:
                return byte.class;
            case CHAR:
                return char.class;
            case DOUBLE:
                return double.class;
            case FLOAT:
                return float.class;
            case INT:
                return int.class;
            case LONG:
                return long.class;
            case SHORT:
                return short.class;
        }
        throw new IllegalStateException("Unknown primitive type : " + n.getType());
    }

    /**
     * A cast has its target type. As the parser, it fails a JLS cast check (JLS 5.5, table 5.5-A), or when the cast
     * function the parser calls for it (intCast, intPyCast, doStringPyCast, and an unboxing cast before a widening one)
     * does not resolve for the operand or does not return the target type.
     */
    private void typeCast(final CastExpr n) {
        final Type targetType = n.getType();
        final Expression operand = n.getExpression();
        if (targetType.containsData(FAILURE)) {
            n.setData(FAILURE, targetType.getData(FAILURE));
            return;
        }
        if (!targetType.containsData(TYPE) || !operand.containsData(TYPE)) {
            return;
        }
        final Class<?> ret = targetType.getData(TYPE);
        final Class<?> exprType = operand.getData(TYPE);

        final boolean fromPrimitive = exprType.isPrimitive();
        final boolean fromBoxedType = TypeUtils.isBoxedType(exprType);
        final Class<?> unboxedExprType = !fromBoxedType ? null : TypeUtils.getUnboxedType(exprType);
        final boolean toPrimitive = ret.isPrimitive();
        final String incompatible =
                "Incompatible types; " + exprType.getName() + " cannot be converted to " + ret.getName();
        boolean isUnboxingAndWidening = false;
        if (toPrimitive) {
            if (fromPrimitive && (ret.equals(boolean.class) ^ exprType.equals(boolean.class))) {
                n.setData(FAILURE, incompatible);
                return;
            }
            if (fromBoxedType) {
                isUnboxingAndWidening = QueryLanguageParser.isWideningPrimitiveConversion(unboxedExprType, ret);
                if (!ret.equals(unboxedExprType)
                        && (boolean.class.equals(ret) ^ Boolean.class.equals(exprType)
                                || char.class.equals(ret) && !Character.class.equals(exprType)
                                || !isUnboxingAndWidening)) {
                    n.setData(FAILURE, incompatible);
                    return;
                }
            }
        } else if (TypeUtils.isBoxedType(ret) && (fromPrimitive || fromBoxedType)
                && !ret.equals(TypeUtils.getBoxedType(exprType))) {
            n.setData(FAILURE, incompatible);
            return;
        }

        final boolean isPyUpgrade = (ret.equals(boolean.class) || ret.equals(Boolean.class) || ret.equals(String.class))
                && exprType.equals(PyObject.class);
        final boolean isPyCast = exprType != QueryLanguageParser.NULL_CLASS
                && QueryLanguageParser.dhqlIsAssignableFrom(PyObject.class, exprType);
        final boolean isRedundantCast = ret.isAssignableFrom(exprType);
        final boolean useCastFunction =
                (toPrimitive && !isRedundantCast && !ret.equals(boolean.class) && !ret.equals(exprType)) || isPyUpgrade;
        if (useCastFunction) {
            final String simpleName = ret.getSimpleName();
            final String castMethodName = isPyCast
                    ? (toPrimitive ? simpleName + "PyCast" : "do" + simpleName + "PyCast")
                    : simpleName + "Cast";
            try {
                Class<?> argType = exprType;
                if (isUnboxingAndWidening) {
                    argType = castReturnType(unboxedExprType.getSimpleName() + "Cast", exprType);
                    if (argType != unboxedExprType) {
                        n.setData(FAILURE, "unboxing cast returns " + argType.getName());
                        return;
                    }
                }
                final Class<?> castType = castReturnType(castMethodName, argType);
                if (castType != ret) {
                    n.setData(FAILURE, castMethodName + " returns " + castType.getName());
                    return;
                }
            } catch (RuntimeException e) {
                n.setData(FAILURE, e.getMessage());
                return;
            }
        }
        n.setData(TYPE, ret);
    }

    private Class<?> castReturnType(final String castMethodName, final Class<?> argType) {
        return overloadResolver.resolveMethod(null, castMethodName, new Class<?>[] {argType}, new Class<?>[1][])
                .getReturnType();
    }

    // Children are already typed.
    private void type(final Expression n) {
        if (n.isNameExpr()) {
            typeName(n.asNameExpr());
        } else if (n.isIntegerLiteralExpr()) {
            typeIntegerLiteral(n.asIntegerLiteralExpr());
        } else if (n.isLongLiteralExpr()) {
            final String value = n.asLongLiteralExpr().getValue();
            try {
                QueryLanguageParser.integerLiteralRadix(value.substring(0, value.length() - 1));
                n.setData(TYPE, long.class);
            } catch (RuntimeException e) {
                n.setData(FAILURE, e.getMessage());
            }
        } else if (n.isDoubleLiteralExpr()) {
            final String value = n.asDoubleLiteralExpr().getValue();
            n.setData(TYPE,
                    Character.toLowerCase(value.charAt(value.length() - 1)) == 'f' ? float.class : double.class);
        } else if (n.isCharLiteralExpr()) {
            n.setData(TYPE, char.class);
        } else if (n.isStringLiteralExpr()) {
            n.setData(TYPE, String.class);
        } else if (n.isBooleanLiteralExpr()) {
            n.setData(TYPE, boolean.class);
        } else if (n.isNullLiteralExpr()) {
            n.setData(TYPE, QueryLanguageParser.NULL_CLASS);
        } else if (n.isCastExpr()) {
            typeCast(n.asCastExpr());
        } else if (n.isEnclosedExpr()) {
            final Expression inner = n.asEnclosedExpr().getInner();
            if (inner.containsData(TYPE)) {
                n.setData(TYPE, inner.getData(TYPE));
            }
        }
    }

    private static void typeName(final NameExpr n) {
        if (!n.containsData(NameResolver.BINDING)) {
            return;
        }
        final NameResolver.Binding binding = n.getData(NameResolver.BINDING);
        if (binding.kind() == NameResolver.Kind.UNRESOLVED) {
            n.setData(FAILURE, "Cannot find variable or class " + n.getNameAsString());
        } else {
            n.setData(TYPE, binding.type());
        }
    }

    // An int literal too large for an int is a long.
    private static void typeIntegerLiteral(final IntegerLiteralExpr n) {
        final long value;
        try {
            value = QueryLanguageParser.parseIntegerLiteral(n.getValue());
        } catch (RuntimeException e) {
            n.setData(FAILURE, e.getMessage());
            return;
        }
        n.setData(TYPE, value < Integer.MIN_VALUE || value > Integer.MAX_VALUE ? long.class : int.class);
    }
}
