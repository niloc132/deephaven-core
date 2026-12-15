//
// Copyright (c) 2016-2026 Deephaven Data Labs and Patent Pending
//
package io.deephaven.engine.table.impl.lang.pass;

import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.expr.Expression;
import io.deephaven.engine.table.impl.lang.JavaExpressionParser;
import io.deephaven.engine.table.impl.lang.QueryLanguageParser;
import io.deephaven.util.QueryConstants;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.Assert.assertTrue;

public class TestTypeAttributor {

    private static final Map<String, Class<?>> VARIABLES = Map.of("X", int.class, "S", String.class);

    // Each expression node in `expression`, in source order, as text:type, text:FAIL, or text:- when untyped.
    private static String types(final String expression) {
        final Expression parsed = JavaExpressionParser.parseExpression(expression);
        new NameResolver(List.of(Math.class.getPackage()), List.of(), List.of(QueryConstants.class), VARIABLES)
                .resolve(parsed);
        new TypeAttributor().attribute(parsed);
        return parsed.findAll(Expression.class).stream().map(TestTypeAttributor::describe)
                .collect(Collectors.joining(" "));
    }

    private static String describe(final Node n) {
        final String type = n.containsData(TypeAttributor.TYPE)
                ? (n.getData(TypeAttributor.TYPE) == QueryLanguageParser.NULL_CLASS ? "null"
                        : n.getData(TypeAttributor.TYPE).getSimpleName())
                : n.containsData(TypeAttributor.FAILURE) ? "FAIL" : "-";
        return n + ":" + type;
    }

    private static void check(final List<String> mismatches, final String expression, final String expected) {
        final String actual = types(expression);
        if (!actual.equals(expected)) {
            mismatches.add(expression + "\n    expected " + expected + "\n    actual   " + actual);
        }
    }

    private static void assertNone(final List<String> mismatches) {
        assertTrue("types differ:\n" + String.join("\n", mismatches), mismatches.isEmpty());
    }

    @Test
    public void literals() {
        final List<String> mismatches = new ArrayList<>();
        check(mismatches, "'a'", "'a':char");
        check(mismatches, "\"s\"", "\"s\":String");
        check(mismatches, "true", "true:boolean");
        check(mismatches, "null", "null:null");
        check(mismatches, "1.5", "1.5:double");
        check(mismatches, "1.5f", "1.5f:float");
        check(mismatches, "1.5F", "1.5F:float");
        check(mismatches, "1", "1:int");
        check(mismatches, "1L", "1L:long");
        check(mismatches, "0xFFFFFFFFFFFFFFFFL", "0xFFFFFFFFFFFFFFFFL:long");
        assertNone(mismatches);
    }

    // An int literal too large for int is a long; hex and binary literals are read unsigned.
    @Test
    public void integerLiteralRange() {
        final List<String> mismatches = new ArrayList<>();
        check(mismatches, "2147483647", "2147483647:int");
        check(mismatches, "2147483648", "2147483648:long");
        check(mismatches, "0x7FFFFFFF", "0x7FFFFFFF:int");
        check(mismatches, "0xFFFFFFFF", "0xFFFFFFFF:long");
        check(mismatches, "1_000", "1_000:int");
        assertNone(mismatches);
    }

    // Literals the parser rejects: a leading zero, which Java reads as octal, in an int or a long literal.
    @Test
    public void rejectedLiterals() {
        final List<String> mismatches = new ArrayList<>();
        check(mismatches, "012", "012:FAIL");
        check(mismatches, "012L", "012L:FAIL");
        assertNone(mismatches);
    }

    @Test
    public void namesAndParentheses() {
        final List<String> mismatches = new ArrayList<>();
        check(mismatches, "X", "X:int");
        check(mismatches, "S", "S:String");
        check(mismatches, "NULL_INT", "NULL_INT:int");
        check(mismatches, "Math", "Math:Math");
        check(mismatches, "nope", "nope:FAIL");
        check(mismatches, "(X)", "(X):int X:int");
        check(mismatches, "((1.5f))", "((1.5f)):float (1.5f):float 1.5f:float");
        check(mismatches, "(nope)", "(nope):- nope:FAIL");
        assertNone(mismatches);
    }

    // A node of a kind not covered yet stays untyped; its children are still typed.
    @Test
    public void uncoveredParent() {
        final List<String> mismatches = new ArrayList<>();
        check(mismatches, "X + 1", "X + 1:- X:int 1:int");
        assertNone(mismatches);
    }
}
