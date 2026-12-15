//
// Copyright (c) 2016-2026 Deephaven Data Labs and Patent Pending
//
package io.deephaven.engine.table.impl.lang.pass;

import com.github.javaparser.ast.DataKey;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.IntegerLiteralExpr;
import com.github.javaparser.ast.expr.NameExpr;
import io.deephaven.engine.table.impl.lang.QueryLanguageParser;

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

    /** Records a {@link #TYPE} or {@link #FAILURE} on every node under {@code root} this pass covers. */
    public void attribute(final Node root) {
        for (final Node child : root.getChildNodes()) {
            attribute(child);
        }
        if (root instanceof Expression) {
            type((Expression) root);
        }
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
