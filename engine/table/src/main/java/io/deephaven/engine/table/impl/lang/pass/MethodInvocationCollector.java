//
// Copyright (c) 2016-2026 Deephaven Data Labs and Patent Pending
//
package io.deephaven.engine.table.impl.lang.pass;

import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import io.deephaven.engine.table.impl.lang.FormulaMethodInvocations;
import io.deephaven.engine.table.impl.lang.QueryLanguageParser;
import io.deephaven.engine.util.PyCallableWrapper;
import org.jpy.PyObject;

import java.lang.reflect.Constructor;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Lists what a formula uses, for the engine and the gRPC expression validators: the methods and constructors it calls,
 * whether it calls a query-scope function implicitly, and the variables it reads. Reads the bound tree after
 * {@link ArgumentConversion}, in source order: a call before the calls in its arguments. Reads only.
 * <p>
 * Listed: each bound call and constructor, the members of its argument conversions, a Python call's declared-return
 * cast function, and for a Python method call {@code obj.m(x)} the {@code getAttribute} and wrapper constructor it
 * prints as; a Python attribute read is its {@code getAttribute}. A call through a query-scope function (a Python
 * callable, or a Groovy closure called by name) is flagged rather than listed, except that a Groovy closure's
 * {@code call} is listed too.
 */
public final class MethodInvocationCollector {

    /** What a formula uses. */
    public static final class Used {
        public final Set<Method> methods = new LinkedHashSet<>();
        public final Set<Constructor<?>> constructors = new LinkedHashSet<>();
        public boolean implicitCalls;
        public final LinkedHashSet<String> variables = new LinkedHashSet<>();

        /** The methods, constructors and implicit-call flag, as the parser's result reports them. */
        public FormulaMethodInvocations invocations() {
            final FormulaMethodInvocations invocations = new FormulaMethodInvocations();
            methods.forEach(invocations::add);
            constructors.forEach(invocations::add);
            if (implicitCalls) {
                invocations.setUsedImplicitCall();
            }
            return invocations;
        }
    }

    private final OverloadResolver overloadResolver;
    private final ClassLookup classLookup;
    private final String pyCallableWrapperImplName;

    /**
     * @param overloadResolver resolves the members the javac source calls that no node binds: a Python call's cast
     *        function, {@code getAttribute}, the wrapper constructor
     * @param classLookup finds the Python method wrapper class
     * @param pyCallableWrapperImplName the class that wraps a Python method called on an object
     */
    public MethodInvocationCollector(final OverloadResolver overloadResolver, final ClassLookup classLookup,
            final String pyCallableWrapperImplName) {
        this.overloadResolver = overloadResolver;
        this.classLookup = classLookup;
        this.pyCallableWrapperImplName = pyCallableWrapperImplName;
    }

    /** What the expression {@code root} uses. */
    public Used collect(final Expression root) {
        final Used used = new Used();
        root.walk(Node.TreeTraversal.PREORDER, n -> {
            if (n instanceof MethodCallExpr) {
                call((MethodCallExpr) n, used);
            } else if (n instanceof ObjectCreationExpr) {
                if (n.containsData(TypeAttributor.MEMBER)) {
                    used.constructors.add((Constructor<?>) n.getData(TypeAttributor.MEMBER));
                }
                conversions(n, used);
            } else if (n instanceof FieldAccessExpr) {
                attributeRead((FieldAccessExpr) n, used);
            } else if (n instanceof NameExpr && n.containsData(NameResolver.BINDING)
                    && n.getData(NameResolver.BINDING).kind() == NameResolver.Kind.VARIABLE) {
                used.variables.add(((NameExpr) n).getNameAsString());
            }
        });
        return used;
    }

    private void call(final MethodCallExpr n, final Used used) {
        if (!n.containsData(TypeAttributor.MEMBER)) {
            return;
        }
        final Method method = (Method) n.getData(TypeAttributor.MEMBER);
        final String name = n.getNameAsString();
        if (!OverloadResolver.isPotentialImplicitCall(name, method.getDeclaringClass())) {
            used.methods.add(method);
        } else {
            // TODO: DH-20402: figure out how to handle this better
            used.implicitCalls = true;
            if (n.getScope().isEmpty()) {
                // f(x) is f.call(x): the function is a variable
                used.variables.add(name);
                if (method.getDeclaringClass() == groovy.lang.Closure.class) {
                    used.methods.add(method);
                }
                pythonReturnCast(n, method, used);
            } else if (PyCallableWrapper.class.isAssignableFrom(method.getDeclaringClass()) && !name.equals("call")) {
                // obj.m(x) is (new <wrapper>(obj.getAttribute("m"))).call(x)
                final Class<?> scopeType = n.getScope().get().getData(TypeAttributor.TYPE);
                final Method getAttribute = overloadResolver.resolveMethod(scopeType,
                        QueryLanguageParser.GET_ATTRIBUTE_METHOD_NAME, new Class<?>[] {String.class},
                        new Class<?>[1][]);
                used.methods.add(getAttribute);
                used.constructors.add(overloadResolver.resolveConstructor(
                        classLookup.findClass(pyCallableWrapperImplName),
                        new Class<?>[] {getAttribute.getReturnType()}, new Class<?>[1][]));
            }
        }
        conversions(n, used);
    }

    // A Python function's call cast to a primitive it declares returning, other than boolean, prints as that type's
    // cast function given the call's Object.
    private void pythonReturnCast(final MethodCallExpr n, final Method method, final Used used) {
        if (!PyCallableWrapper.class.isAssignableFrom(method.getDeclaringClass())
                || !n.containsData(TypeAttributor.TYPE)) {
            return;
        }
        final Class<?> type = n.getData(TypeAttributor.TYPE);
        if (type.isPrimitive() && type != boolean.class) {
            used.methods.add(overloadResolver.resolveMethod(null, type.getSimpleName() + "Cast",
                    new Class<?>[] {Object.class}, new Class<?>[1][]));
        }
    }

    // The methods ArgumentConversion recorded to convert a call's arguments.
    private static void conversions(final Node call, final Used used) {
        if (!call.containsData(ArgumentConversion.CONVERSIONS)) {
            return;
        }
        for (final List<Member> chain : call.getData(ArgumentConversion.CONVERSIONS)) {
            for (final Member member : chain) {
                if (member instanceof Method) {
                    used.methods.add((Method) member);
                }
            }
        }
    }

    // A field read on a Python object is its getAttribute call.
    private void attributeRead(final FieldAccessExpr n, final Used used) {
        if (n.containsData(TypeAttributor.TYPE) && n.getData(TypeAttributor.TYPE) == PyObject.class
                && n.getScope().containsData(TypeAttributor.TYPE)) {
            used.methods.add(overloadResolver.resolveMethod(n.getScope().getData(TypeAttributor.TYPE),
                    QueryLanguageParser.GET_ATTRIBUTE_METHOD_NAME, new Class<?>[] {String.class},
                    new Class<?>[1][]));
        }
    }
}
