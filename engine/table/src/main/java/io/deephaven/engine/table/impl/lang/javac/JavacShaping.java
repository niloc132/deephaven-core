//
// Copyright (c) 2016-2026 Deephaven Data Labs and Patent Pending
//
package io.deephaven.engine.table.impl.lang.javac;

import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.TokenRange;
import com.github.javaparser.ast.*;
import com.github.javaparser.ast.body.AnnotationDeclaration;
import com.github.javaparser.ast.body.AnnotationMemberDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.ConstructorDeclaration;
import com.github.javaparser.ast.body.EnumConstantDeclaration;
import com.github.javaparser.ast.body.EnumDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.InitializerDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.comments.BlockComment;
import com.github.javaparser.ast.comments.LineComment;
import com.github.javaparser.ast.comments.MarkdownComment;
import com.github.javaparser.ast.comments.TraditionalJavadocComment;
import com.github.javaparser.ast.expr.ArrayAccessExpr;
import com.github.javaparser.ast.expr.ArrayCreationExpr;
import com.github.javaparser.ast.expr.ArrayInitializerExpr;
import com.github.javaparser.ast.expr.AssignExpr;
import com.github.javaparser.ast.expr.BinaryExpr;
import com.github.javaparser.ast.expr.BooleanLiteralExpr;
import com.github.javaparser.ast.expr.CastExpr;
import com.github.javaparser.ast.expr.CharLiteralExpr;
import com.github.javaparser.ast.expr.ClassExpr;
import com.github.javaparser.ast.expr.ConditionalExpr;
import com.github.javaparser.ast.expr.DoubleLiteralExpr;
import com.github.javaparser.ast.expr.EnclosedExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.InstanceOfExpr;
import com.github.javaparser.ast.expr.IntegerLiteralExpr;
import com.github.javaparser.ast.expr.LambdaExpr;
import com.github.javaparser.ast.expr.LiteralExpr;
import com.github.javaparser.ast.expr.LongLiteralExpr;
import com.github.javaparser.ast.expr.MarkerAnnotationExpr;
import com.github.javaparser.ast.expr.MemberValuePair;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.MethodReferenceExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.NormalAnnotationExpr;
import com.github.javaparser.ast.expr.NullLiteralExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.expr.SingleMemberAnnotationExpr;
import com.github.javaparser.ast.expr.StringLiteralExpr;
import com.github.javaparser.ast.expr.SuperExpr;
import com.github.javaparser.ast.expr.ThisExpr;
import com.github.javaparser.ast.expr.TypeExpr;
import com.github.javaparser.ast.expr.UnaryExpr;
import com.github.javaparser.ast.expr.VariableDeclarationExpr;
import com.github.javaparser.ast.stmt.AssertStmt;
import com.github.javaparser.ast.stmt.BlockStmt;
import com.github.javaparser.ast.stmt.BreakStmt;
import com.github.javaparser.ast.stmt.CatchClause;
import com.github.javaparser.ast.stmt.ContinueStmt;
import com.github.javaparser.ast.stmt.DoStmt;
import com.github.javaparser.ast.stmt.EmptyStmt;
import com.github.javaparser.ast.stmt.ExplicitConstructorInvocationStmt;
import com.github.javaparser.ast.stmt.ExpressionStmt;
import com.github.javaparser.ast.stmt.ForStmt;
import com.github.javaparser.ast.stmt.IfStmt;
import com.github.javaparser.ast.stmt.LabeledStmt;
import com.github.javaparser.ast.stmt.ReturnStmt;
import com.github.javaparser.ast.stmt.SwitchStmt;
import com.github.javaparser.ast.stmt.SynchronizedStmt;
import com.github.javaparser.ast.stmt.ThrowStmt;
import com.github.javaparser.ast.stmt.TryStmt;
import com.github.javaparser.ast.stmt.WhileStmt;
import com.github.javaparser.ast.type.ArrayType;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.ast.type.PrimitiveType;
import com.github.javaparser.ast.type.TypeParameter;
import com.github.javaparser.ast.type.VoidType;
import com.github.javaparser.ast.type.WildcardType;
import com.github.javaparser.ast.visitor.GenericVisitor;
import com.github.javaparser.ast.visitor.GenericVisitorAdapter;
import com.github.javaparser.ast.visitor.GenericVisitorWithDefaults;
import com.github.javaparser.ast.visitor.VoidVisitor;
import io.deephaven.base.verify.Assert;
import io.deephaven.configuration.Configuration;
import io.deephaven.engine.table.impl.lang.FormulaMethodInvocations;
import io.deephaven.engine.table.impl.lang.pass.ArgumentConversion;
import io.deephaven.engine.table.impl.lang.pass.ClassLookup;
import io.deephaven.engine.table.impl.lang.pass.NameResolver;
import io.deephaven.engine.table.impl.lang.pass.OperatorLowering;
import io.deephaven.engine.table.impl.lang.pass.OverloadResolver;
import io.deephaven.engine.table.impl.lang.pass.PythonCallPass;
import io.deephaven.engine.table.impl.lang.pass.TypeAttributor;
import io.deephaven.engine.util.PyCallableWrapper;
import io.deephaven.engine.util.PyCallableWrapper.ColumnChunkArgument;
import io.deephaven.engine.util.PyCallableWrapper.ConstantChunkArgument;
import io.deephaven.util.type.TypeUtils;
import io.deephaven.vector.ObjectVector;
import org.jetbrains.annotations.NotNull;
import org.jpy.PyObject;

import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

import static io.deephaven.engine.table.impl.lang.QueryLanguageParser.*;

/**
 * Rewrites a typed, bound and lowered expression into the Java source javac compiles for it: Python calls through their
 * wrappers, argument conversions as casts and calls, conditionals' null constants and boxing, and the parentheses javac
 * needs. Returns the expression's type. Only the javac backend uses it.
 */
public final class JavacShaping extends GenericVisitorAdapter<Class<?>, JavacShaping.VisitArgs> {
    /** As QueryLanguageParser's: the test-mode comparison of this visit's types with TypeAttributor's. */
    private static final boolean VERIFY_AST_CHANGES =
            Configuration.getInstance().getBooleanWithDefault("QueryLanguageParser.verifyAstChanges", false);

    private final Map<String, Class<?>> variables;
    private final Map<String, Object> queryScopeVariables;
    private final Set<String> columnVariables;
    private final Set<String> variablesUsed;
    private final FormulaMethodInvocations formulaMethodInvocations;
    private final NameResolver nameResolver;
    private final OverloadResolver overloadResolver;
    private final ClassLookup classLookup;
    private final boolean unboxArguments;
    private final String pyCallableWrapperImplName;

    /**
     * @param variables variable names and their declared types
     * @param queryScopeVariables the query-scope values, by name
     * @param columnVariables the names that are columns
     * @param variablesUsed receives the name of each variable the expression reads
     * @param formulaMethodInvocations receives each method and constructor the expression calls
     * @param nameResolver binds the names this visit creates
     * @param overloadResolver resolves the calls this visit creates, and under verifyAstChanges the user's
     * @param classLookup finds the classes the types this visit creates name
     * @param unboxArguments whether a boxed argument to a primitive parameter is unboxed
     * @param pyCallableWrapperImplName the class that wraps a Python method called on an object
     */
    public JavacShaping(final Map<String, Class<?>> variables, final Map<String, Object> queryScopeVariables,
            final Set<String> columnVariables, final Set<String> variablesUsed,
            final FormulaMethodInvocations formulaMethodInvocations, final NameResolver nameResolver,
            final OverloadResolver overloadResolver, final ClassLookup classLookup, final boolean unboxArguments,
            final String pyCallableWrapperImplName) {
        this.variables = variables;
        this.queryScopeVariables = queryScopeVariables;
        this.columnVariables = columnVariables;
        this.variablesUsed = variablesUsed;
        this.formulaMethodInvocations = formulaMethodInvocations;
        this.nameResolver = nameResolver;
        this.overloadResolver = overloadResolver;
        this.classLookup = classLookup;
        this.unboxArguments = unboxArguments;
        this.pyCallableWrapperImplName = pyCallableWrapperImplName;
        this.typeRecorder = VERIFY_AST_CHANGES ? new TypeRecorder() : this;
    }

    /** Rewrites {@code root} in place, which may replace it in its parent, and returns its type. */
    public Class<?> apply(final Node root) {
        return root.accept(typeRecorder, VisitArgs.FULL);
    }

    // Binds the names under node, which this visit just created; returns node.
    private <T extends Node> T bindCreatedNames(final T node) {
        nameResolver.resolve(node);
        return node;
    }

    // The visitor every internal visit goes through: this one, or under verifyAstChanges a TypeRecorder.
    private final GenericVisitor<Class<?>, VisitArgs> typeRecorder;

    /** The type the parser's visit returned for a node, recorded under verifyAstChanges. */
    private static final DataKey<Class<?>> VISITED_TYPE = new DataKey<>() {};

    /** Nodes two visits typed differently, under verifyAstChanges. */
    private final List<String> inconsistentlyTyped = new ArrayList<>();

    // Records each visit's result on the node it visited, for checkTypes.
    private final class TypeRecorder extends GenericVisitorWithDefaults<Class<?>, VisitArgs> {
        @Override
        public Class<?> defaultAction(final Node n, final VisitArgs args) {
            final Class<?> type = n.accept(JavacShaping.this, args);
            if (type != null) {
                recordVisitedType(n, type);
                if (n.containsData(OperatorLowering.LOWERED_FROM)) {
                    // the user's operator, cast or indexing is never visited itself; its call stands for it
                    recordVisitedType(n.getData(OperatorLowering.LOWERED_FROM), type);
                }
            }
            return type;
        }

        private void recordVisitedType(final Node n, final Class<?> type) {
            if (n.containsData(VISITED_TYPE) && n.getData(VISITED_TYPE) != type) {
                inconsistentlyTyped.add(n + ": visited as " + n.getData(VISITED_TYPE).getName() + " and "
                        + type.getName());
            }
            n.setData(VISITED_TYPE, type);
        }

        @Override
        @SuppressWarnings({"rawtypes", "unchecked"})
        public Class<?> defaultAction(final NodeList n, final VisitArgs args) {
            return (Class<?>) n.accept(JavacShaping.this, args);
        }
    }

    /** The method or constructor the parser chose for a node the user wrote, recorded under verifyAstChanges. */
    private static final DataKey<Executable> CHOSEN_MEMBER = new DataKey<>() {};

    /** The node the user wrote that a node the parser created stands for, recorded under verifyAstChanges. */
    private static final DataKey<Node> REWRITTEN_FROM = new DataKey<>() {};

    // Under verifyAstChanges, marks created as standing for original, or for the node original stands for.
    private static void rewrittenFrom(final Node created, final Node original) {
        if (VERIFY_AST_CHANGES) {
            created.setData(REWRITTEN_FROM, standsFor(original));
        }
    }

    // Under verifyAstChanges, records member as chosen for n, or for the node n stands for.
    private static void recordMember(final Node n, final Executable member) {
        if (VERIFY_AST_CHANGES) {
            standsFor(n).setData(CHOSEN_MEMBER, member);
        }
    }

    // The node the user wrote that n was rewritten or lowered from, else n.
    private static Node standsFor(final Node n) {
        if (n.containsData(REWRITTEN_FROM)) {
            return n.getData(REWRITTEN_FROM);
        }
        return n.containsData(OperatorLowering.LOWERED_FROM) ? n.getData(OperatorLowering.LOWERED_FROM) : n;
    }

    /**
     * Under verifyAstChanges, after {@link #apply}: compares TypeAttributor's types and members with this visit's on
     * {@code userNodes}, the nodes the user wrote, and reports every difference at once.
     */
    public void checkTypes(final List<Node> userNodes) {
        final List<String> differences = new ArrayList<>(inconsistentlyTyped);
        differences.addAll(conversionDifferences);
        for (final Node n : userNodes) {
            if (!n.containsData(VISITED_TYPE)) {
                continue;
            }
            final Class<?> visited = n.getData(VISITED_TYPE);
            if (n.containsData(TypeAttributor.TYPE)) {
                final Class<?> attributed = n.getData(TypeAttributor.TYPE);
                if (attributed != visited) {
                    differences.add(n + ": parser " + visited.getName() + ", attributor " + attributed.getName());
                }
                final Executable chosen = n.containsData(CHOSEN_MEMBER) ? n.getData(CHOSEN_MEMBER) : null;
                final Executable recorded =
                        n.containsData(TypeAttributor.MEMBER) ? n.getData(TypeAttributor.MEMBER) : null;
                if (!Objects.equals(chosen, recorded)) {
                    differences.add(n + ": parser chose " + chosen + ", attributor " + recorded);
                }
            } else if (n.containsData(TypeAttributor.FAILURE)) {
                differences.add(n + ": parser " + visited.getName() + ", attributor failed: "
                        + n.getData(TypeAttributor.FAILURE));
            } else {
                differences.add(n + " (" + n.getClass().getSimpleName() + "): parser " + visited.getName()
                        + ", attributor untyped");
            }
        }
        if (!differences.isEmpty()) {
            throw new ParserVerificationFailure("Type attributor differs:\n    " + String.join("\n    ", differences));
        }
    }

    private final HashMap<Node, Class<?>> cachedTypes = new HashMap<>();

    private Class<?>[] visitArguments(Expression[] arguments, VisitArgs args) {
        ArrayList<Class<?>> types = new ArrayList<>();
        for (final Expression argument : arguments) {
            types.add(args.isFullVisit()
                    ? argument.accept(typeRecorder, args)
                    : typeOnly(argument));
        }
        return types.toArray(new Class[0]);
    }

    private Class<?> findClass(String name) {
        return classLookup.findClass(name);
    }

    private Class<?> findNestedClass(Class<?> enclosingClass, String nestedClassName) {
        return classLookup.findNestedClass(enclosingClass, nestedClassName);
    }

    /**
     * Gets the type arguments corresponding to the {@code expressions}, if there are any declared.
     *
     * @param expressions The expressions to check type arguments for.
     * @return An array with the same length as {@code expressions},
     */
    private Class<?>[][] getTypeArguments(Expression... expressions) {
        return overloadResolver.typeArguments(expressions);
    }

    /**
     * Replaces {@code origExpr} with {@code newExpr} in {@code parentNode}. Throws an exception if {@code origExpr}
     * could not be found in the parent.
     *
     * @param parentNode The parent node in which a child should be replaced
     * @param origExpr The original expression to find & replace in the {@code parentNode}
     * @param newExpr The new expression to put in the place of the {@code origExpr}
     */
    private static void replaceChildExpression(Node parentNode, Expression origExpr, Expression newExpr) {
        if (parentNode.replace(origExpr, newExpr)) {
            final Node newExprParent = newExpr.getParentNode().orElse(null);
            Assert.eq(newExprParent, "newExprParent", parentNode, "parentNode");
            return;
        }
        throw new IllegalStateException(
                "Could not replace expression within parent of type " + parentNode.getClass().getSimpleName());
    }

    private Class<?> getTypeWithCaching(Node n) {
        if (!cachedTypes.containsKey(n)) {
            Class<?> r = typeOnly(n);
            cachedTypes.putIfAbsent(n, r);
        }
        return cachedTypes.get(n);
    }

    /**
     * A node's type by a type-only visit, which also rewrites it, cached. For binary operands and conditional branches,
     * whose parentheses (isNull's Object cast, the Boolean wrap) are decided from the rewritten node's class. Goes with
     * the lowering passes.
     */
    private Class<?> typeByVisit(final Node n) {
        if (!visitedTypes.containsKey(n)) {
            visitedTypes.putIfAbsent(n, n.accept(typeRecorder, VisitArgs.TYPE_ONLY));
        }
        return visitedTypes.get(n);
    }

    private final HashMap<Node, Class<?>> visitedTypes = new HashMap<>();

    // A node's type without a full visit: TypeAttributor's, else a type-only visit, which may rewrite the node.
    private Class<?> typeOnly(final Node n) {
        if (n.containsData(TypeAttributor.TYPE)) {
            if (VERIFY_AST_CHANGES && n instanceof com.github.javaparser.ast.type.Type) {
                // a type name's visit rewrites nothing (a cast's type prints the same either way), so visit it too
                // for checkTypes to compare: a cast's target is otherwise never visited
                n.accept(typeRecorder, VisitArgs.TYPE_ONLY);
            }
            return n.getData(TypeAttributor.TYPE);
        }
        return n.accept(typeRecorder, VisitArgs.TYPE_ONLY);
    }

    /**
     * Converts the provided argument {@code expressions} for the given {@code executable} so that the expressions whose
     * types (expressionTypes) do not match the corresponding declared argument types ({@code argumentTypes}) may still
     * be used as arguments.
     * <p>
     * Conversions include casts & unwrapping of Vectors to Java arrays.
     *
     * @param executable The executable (method) to be called
     * @param argumentTypes The argument types of {@code executable}
     * @param expressionTypes The types of the {@code expressions} to be passed as arguments
     * @param typeArguments The actual type arguments corresponding to the expressions
     * @param expressions The actual expressions
     * @return An array of new expressions that maintain the 'meaning' of the input {@code expressions} but are
     *         appropriate to pass to {@code executable}
     */
    private Expression[] convertParameters(final Node call, final Executable executable,
            final Class<?>[] argumentTypes, final Class<?>[] expressionTypes,
            final Class<?>[][] typeArguments, Expression[] expressions) {
        // TODO BEFORE MERGE (DH-24517 N3.3): the decision as ArgumentConversion records it, for checkConversions;
        // the call's text is built from its arguments, as placeholders stand among the call's own while it converts
        final String callText = VERIFY_AST_CHANGES ? describe(call, expressions) : null;
        final List<List<Member>> decided = new ArrayList<>();
        for (int i = 0; i < expressions.length; i++) {
            decided.add(new ArrayList<>());
        }
        Integer collectedFrom = null;

        // For Python callables, all Vector columns should be converted into arrays
        if (PyCallableWrapper.class.isAssignableFrom(executable.getDeclaringClass())) {
            for (int ei = 0; ei < expressionTypes.length; ei++) {
                if (isTypedVector(expressionTypes[ei])) {
                    decided.get(ei).add(vectorToArray(expressionTypes[ei], typeArguments[ei]));
                    // replace node in its parent, otherwise setArguments() will clear the parent of 'expressions[ei]'
                    expressions[ei].replace(new DummyExpr());

                    expressions[ei] =
                            new MethodCallExpr(bindCreatedNames(new NameExpr("VectorConversions")),
                                    "nullSafeVectorToArray",
                                    new NodeList<>(expressions[ei]));
                    // To prevent JPY from unpacking a non-primitive array to make sure the result array is treated
                    // as a single argument
                    if (ObjectVector.class.isAssignableFrom(expressionTypes[ei])) {
                        expressions[ei] = new CastExpr(
                                StaticJavaParser.parseClassOrInterfaceType("java.lang.Object"),
                                expressions[ei]);
                        expressionTypes[ei] = Object.class;
                    } else {
                        expressionTypes[ei] = OverloadResolver.convertVector(expressionTypes[ei],
                                typeArguments[ei] == null ? null : typeArguments[ei][0]);
                    }
                }
            }
        }



        final int nArgs = argumentTypes.length; // Number of declared arguments
        for (int ai = 0; ai < (executable.isVarArgs() ? nArgs - 1 : nArgs); ai++) {
            if (argumentTypes[ai] != expressionTypes[ai] && argumentTypes[ai].isPrimitive()
                    && expressionTypes[ai].isPrimitive()) {
                decided.get(ai).add(castFunction(argumentTypes[ai], expressionTypes[ai]));
                // replace node in its parent, otherwise setArguments() will clear the parent of 'expressions[ai]'
                expressions[ai].replace(new DummyExpr());
                expressions[ai] = new CastExpr(
                        new PrimitiveType(PrimitiveType.Primitive
                                .valueOf(argumentTypes[ai].getSimpleName().toUpperCase())),
                        expressions[ai]);
            } else if (unboxArguments && argumentTypes[ai].isPrimitive() && !expressionTypes[ai].isPrimitive()) {
                // note: the setArguments() bug does not arise here in practice, since nodes representing boxed types
                // are not replaced by the parser, but it is better to insert the DummyExpr anyway as future-proofing.
                expressions[ai].replace(new DummyExpr());
                if (expressionTypes[ai] == NULL_CLASS) {
                    decided.get(ai).add(ArgumentConversion.nullConstant(argumentTypes[ai]));
                    expressions[ai] =
                            new FieldAccessExpr(bindCreatedNames(new NameExpr("io.deephaven.util.QueryConstants")),
                                    "NULL_" + argumentTypes[ai].getSimpleName().toUpperCase());
                } else {
                    decided.get(ai).addAll(unboxing(expressionTypes[ai], argumentTypes[ai]));
                    expressions[ai] = unboxArgument(expressions[ai], expressionTypes[ai], argumentTypes[ai]);
                }
            } else if (argumentTypes[ai].isArray() && isTypedVector(expressionTypes[ai])) {
                decided.get(ai).add(vectorToArray(expressionTypes[ai], typeArguments[ai]));
                // note: the setArguments() bug does not arise here in practice, since nodes representing a Vector
                // are not replaced by the parser, but it is better to insert the DummyExpr anyway as future-proofing.
                expressions[ai].replace(new DummyExpr());
                expressions[ai] =
                        new MethodCallExpr(bindCreatedNames(new NameExpr("VectorConversions")), "nullSafeVectorToArray",
                                new NodeList<>(expressions[ai]));
                expressionTypes[ai] = OverloadResolver.convertVector(expressionTypes[ai],
                        typeArguments[ai] == null ? null : typeArguments[ai][0]);
            }
        }

        if (executable.isVarArgs()) {
            Class<?> varArgType = argumentTypes[nArgs - 1].getComponentType();

            boolean allExpressionTypesArePrimitive = true;

            final int nArgExpressions = expressionTypes.length;
            final int lastArgIndex = expressions.length - 1;
            // If there's only one arg expression provided, and it's a Vector, and the varArgType
            // *isn't* Vector, then convert the Vector to a Java array
            if (nArgExpressions == nArgs
                    && varArgType != expressionTypes[lastArgIndex]
                    && isTypedVector(expressionTypes[lastArgIndex])) {
                decided.get(lastArgIndex)
                        .add(vectorToArray(expressionTypes[lastArgIndex], typeArguments[lastArgIndex]));
                // note: the setArguments() bug does not arise here in practice, since nodes representing a Vector
                // are not replaced by the parser, but it is better to insert the DummyExpr anyway as future-proofing.
                expressions[lastArgIndex].replace(new DummyExpr());
                expressions[lastArgIndex] =
                        new MethodCallExpr(bindCreatedNames(new NameExpr("VectorConversions")), "nullSafeVectorToArray",
                                new NodeList<>(expressions[lastArgIndex]));
                expressionTypes[lastArgIndex] = OverloadResolver.convertVector(expressionTypes[lastArgIndex],
                        typeArguments[lastArgIndex] == null ? null : typeArguments[lastArgIndex][0]);
                allExpressionTypesArePrimitive = false;
            } else if (nArgExpressions == nArgs
                    && dhqlIsAssignableFrom(argumentTypes[lastArgIndex], expressionTypes[lastArgIndex])) {
                allExpressionTypesArePrimitive = false;
            } else {
                collectedFrom = nArgs - 1;
                for (int ei = nArgs - 1; ei < nArgExpressions; ei++) {
                    // iterate over the vararg argument expressions
                    if (varArgType == expressionTypes[ei]) {
                        continue;
                    }

                    if (varArgType.isPrimitive() && expressionTypes[ei].isPrimitive()) {
                        decided.get(ei).add(castFunction(varArgType, expressionTypes[ei]));
                        // cast primitives to the appropriate type
                        // replace node in its parent, otherwise setArguments() will clear the parent of
                        // 'expressions[ei]'
                        expressions[ei].replace(new DummyExpr());
                        expressions[ei] = new CastExpr(
                                new PrimitiveType(PrimitiveType.Primitive
                                        .valueOf(varArgType.getSimpleName().toUpperCase())),
                                expressions[ei]);
                    } else if (unboxArguments && varArgType.isPrimitive() && !expressionTypes[ei].isPrimitive()) {
                        // replace node in its parent, otherwise setArguments() will clear the parent of
                        // 'expressions[ei]'
                        expressions[ei].replace(new DummyExpr());
                        decided.get(ei).addAll(unboxing(expressionTypes[ei], varArgType));
                        expressions[ei] = unboxArgument(expressions[ei], expressionTypes[ei], varArgType);
                    } else if (!expressionTypes[ei].isPrimitive()) {
                        allExpressionTypesArePrimitive = false;
                    }
                }
            }

            if ((TypeUtils.isBoxedType(varArgType) || varArgType.isPrimitive()) && allExpressionTypesArePrimitive) {
                // method invocation is ambiguous when both boxed and primitive versions of the method exist
                Expression[] temp = new Expression[nArgs];
                Expression[] varArgExpressions = new Expression[nArgExpressions - nArgs + 1];
                System.arraycopy(expressions, 0, temp, 0, temp.length - 1);
                System.arraycopy(expressions, nArgs - 1, varArgExpressions, 0,
                        varArgExpressions.length);

                for (Expression expr : varArgExpressions) {
                    // replace node in its parent, otherwise setArguments() will clear the parent of 'expr''
                    expr.replace(new DummyExpr());
                }

                NodeList<ArrayCreationLevel> levels = new NodeList<>(new ArrayCreationLevel());
                com.github.javaparser.ast.type.Type elementType;
                if (varArgType.isPrimitive()) {
                    // wrap the vararg argument expressions in a primitive array:
                    elementType = new PrimitiveType(PrimitiveType.Primitive.valueOf(
                            varArgType.getSimpleName().toUpperCase()));
                } else {
                    // wrap the vararg argument expressions in a boxed array:
                    elementType = StaticJavaParser.parseClassOrInterfaceType(varArgType.getSimpleName());
                }
                temp[temp.length - 1] = new ArrayCreationExpr(
                        elementType, levels, new ArrayInitializerExpr(new NodeList<>(varArgExpressions)));

                expressions = temp;
            }
        }

        checkConversions(call, callText, decided, collectedFrom);
        return expressions;
    }

    // TODO BEFORE MERGE (DH-24517 N3.3): the transitional comparison of this visit's conversions with
    // ArgumentConversion's, under verifyAstChanges, on each call's first conversion (a later visit sees converted
    // arguments). Goes with the decision code when JavacShaping renders the data.
    private final List<String> conversionDifferences = new ArrayList<>();
    private final Set<Node> conversionsChecked = Collections.newSetFromMap(new IdentityHashMap<>());

    private static String describe(final Node call, final Expression[] arguments) {
        final String name = call instanceof MethodCallExpr
                ? ((MethodCallExpr) call).getNameAsString()
                : "new " + ((ObjectCreationExpr) call).getType();
        return Arrays.stream(arguments).map(String::valueOf).collect(Collectors.joining(", ", name + "(", ")"));
    }

    private void checkConversions(final Node call, final String callText, final List<List<Member>> decided,
            final Integer collectedFrom) {
        if (!VERIFY_AST_CHANGES || !call.containsData(ArgumentConversion.CONVERSIONS)
                || !conversionsChecked.add(call)) {
            return;
        }
        final List<List<Member>> recorded = call.getData(ArgumentConversion.CONVERSIONS);
        final Integer recordedFrom = call.containsData(ArgumentConversion.COLLECTED_FROM)
                ? call.getData(ArgumentConversion.COLLECTED_FROM)
                : null;
        if (!recorded.equals(decided) || !Objects.equals(recordedFrom, collectedFrom)) {
            conversionDifferences.add(callText + ": recorded " + recorded + " collected from " + recordedFrom
                    + ", visit " + decided + " collected from " + collectedFrom);
        }
    }

    private final Set<Node> receiversChecked = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<Node> branchesChecked = Collections.newSetFromMap(new IdentityHashMap<>());

    // decided is null for no conversion, as the key is then absent.
    private void checkConversion(final Node n, final DataKey<?> key, final Object decided, final Set<Node> checked) {
        if (!VERIFY_AST_CHANGES || !checked.add(n)) {
            return;
        }
        final Object recorded = n.containsData(key) ? n.getData(key) : null;
        if (!Objects.equals(recorded, decided)) {
            conversionDifferences.add(n + ": recorded " + recorded + ", visit " + decided);
        }
    }

    private Member castFunction(final Class<?> target, final Class<?> argType) {
        return overloadResolver.resolveMethod(null, target.getSimpleName() + "Cast", new Class<?>[] {argType},
                new Class<?>[1][]);
    }

    private Member vectorToArray(final Class<?> vectorType, final Class<?>[] typeArguments) {
        return overloadResolver.resolveMethod(io.deephaven.vector.VectorConversions.class, "nullSafeVectorToArray",
                new Class<?>[] {vectorType}, new Class<?>[][] {typeArguments});
    }

    // As unboxArgument: the box's xValue(), then the cast function when the parameter is wider.
    private List<Member> unboxing(final Class<?> argType, final Class<?> paramType) {
        final Class<?> unboxed = TypeUtils.getUnboxedType(argType);
        if (unboxed == null) {
            return List.of();
        }
        final Member unbox = ArgumentConversion.unboxing(argType, unboxed);
        return unboxed == paramType ? List.of(unbox) : List.of(unbox, castFunction(paramType, unboxed));
    }

    // ------------------------------------------------------------------------------------------------------------------------------------------------------------------

    @Override
    public Class<?> visit(NameExpr n, VisitArgs args) {
        final String nameStr = n.getNameAsString();
        // every name is bound: the user's before the visit, the parser's where it creates them
        if (!n.containsData(NameResolver.BINDING)) {
            throw new IllegalStateException("Name was not bound: " + nameStr);
        }
        final NameResolver.Binding binding = n.getData(NameResolver.BINDING);
        switch (binding.kind()) {
            case VARIABLE:
                variablesUsed.add(nameStr);
                return binding.type();
            case UNRESOLVED:
                throw new ParserResolutionFailure("Cannot find variable or class " + nameStr);
            default:
                return binding.type();
        }
    }

    @Override
    public Class<?> visit(PrimitiveType n, VisitArgs args) {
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

    @Override
    public Class<?> visit(ArrayAccessExpr n, VisitArgs args) {
        final Class<?> type = typeOnly(n.getName());
        if (!type.isArray()) {
            // OperatorLowering made indexing anything else a get call
            throw new IllegalStateException("Indexing not lowered: " + n);
        }
        n.getName().accept(typeRecorder, args);
        n.getIndex().accept(typeRecorder, args);
        return type.getComponentType();
    }

    @Override
    public Class<?> visit(final BinaryExpr n, VisitArgs args) {
        BinaryExpr.Operator op = n.getOperator();

        Class<?> lhType = typeByVisit(n.getLeft());
        Class<?> rhType = typeByVisit(n.getRight());

        // Now get the updated left/right expressions. (We must retrieve these after running getTypeWithCaching(),
        // since the original left/right nodes in the BinaryExpr may have been replaced while traversing the tree.)
        final Expression leftExpr = n.getLeft();
        final Expression rightExpr = n.getRight();

        if ((lhType == String.class || rhType == String.class) && op == BinaryExpr.Operator.PLUS) {

            leftExpr.accept(typeRecorder, args);
            rightExpr.accept(typeRecorder, args);

            return String.class;
        }

        // For boolean operations that don't involve Deephaven's ordering guarantees or null handling,
        // the operation can be printed as-is instead of using QueryLanguageFunctionUtil methods.
        final boolean isPrimitiveBooleanOperation =
                boolean.class.equals(lhType) && boolean.class.equals(rhType) && (op == BinaryExpr.Operator.EQUALS
                        || op == BinaryExpr.Operator.NOT_EQUALS
                        || op == BinaryExpr.Operator.BINARY_OR
                        || op == BinaryExpr.Operator.BINARY_AND
                        || op == BinaryExpr.Operator.XOR);
        if (op == BinaryExpr.Operator.OR || op == BinaryExpr.Operator.AND || isPrimitiveBooleanOperation) {

            leftExpr.accept(typeRecorder, args);
            rightExpr.accept(typeRecorder, args);

            return boolean.class;
        }

        // OperatorLowering made every other operator a call of its function
        throw new IllegalStateException("Operator not lowered: " + n);
    }

    @Override
    public Class<?> visit(UnaryExpr n, VisitArgs args) {
        final Class<?> ret = getTypeWithCaching(n.getExpression());
        if (!boolean.class.equals(ret)) {
            // OperatorLowering made it not() or negate() on anything else
            throw new IllegalStateException("Unary operator not lowered: " + n);
        }
        // a primitive boolean needs no not() method; it can't be null
        final Class<?> retForCheck = n.getExpression().accept(typeRecorder, args);
        Assert.equals(retForCheck, "retForCheck", ret, "ret");
        return ret;
    }

    @Override
    public Class<?> visit(CastExpr n, VisitArgs args) {
        // resolve the target type:
        final Class<?> ret = typeOnly(n.getType());
        final String targetTypeSimpleName = ret.getSimpleName();
        final Expression origExprToCast = n.getExpression();

        // retrieve the expression's type
        final Class<?> exprType = typeOnly(origExprToCast);

        final boolean fromPrimitive = exprType.isPrimitive();
        final boolean fromBoxedType = TypeUtils.isBoxedType(exprType);
        final Class<?> unboxedExprType = !fromBoxedType ? null : TypeUtils.getUnboxedType(exprType);

        final boolean toPrimitive = ret.isPrimitive();
        final boolean isUnboxingAndWidening;

        /*
         * Here are the rules for casting: https://docs.oracle.com/javase/specs/jls/se8/html/jls-5.html#jls-5.5
         *
         * First, we should ensure the cast does not violate the Java Language Specification.
         */
        if (toPrimitive) { // Casting to a primitive
            /*
             * booleans can only be cast to booleans, and only booleans can be cast to booleans. See table 5.5-A at the
             * link above.
             *
             * The JLS also places restrictions on conversions from boxed types to primitives (again, see table 5.5-A).
             */
            if (fromPrimitive && (ret.equals(boolean.class) ^ exprType.equals(boolean.class))) {
                throw new IncompatibleTypesException(
                        "Incompatible types; " + exprType.getName() + " cannot be converted to " + ret.getName());
            }

            // Now check validity if we're converting from a boxed type:
            if (fromBoxedType) {
                isUnboxingAndWidening = isWideningPrimitiveConversion(unboxedExprType, ret);
                // Unboxing and Identity conversions are always OK
                if (!ret.equals(unboxedExprType) &&
                /*
                 * Boolean is the only boxed type that can be cast to boolean, and boolean is the only primitive type to
                 * which Boolean can be cast:
                 */
                        (boolean.class.equals(ret) ^ Boolean.class.equals(exprType)
                                // Only Character can be cast to char:
                                || char.class.equals(ret) && !Character.class.equals(exprType)
                                // Other than that, only widening conversions are allowed:
                                || !isUnboxingAndWidening)) {
                    throw new IncompatibleTypesException(
                            "Incompatible types; " + exprType.getName() + " cannot be converted to " + ret.getName());
                }
            } else {
                isUnboxingAndWidening = false;
            }
        }
        /*
         * When casting primitives to boxed types, only boxing conversions are allowed When casting boxed types to boxed
         * types, only the identity conversion is allowed
         */
        else {
            if (io.deephaven.util.type.TypeUtils.isBoxedType(ret) && (fromPrimitive || fromBoxedType)
                    && !(ret.equals(io.deephaven.util.type.TypeUtils.getBoxedType(exprType)))) {
                throw new IncompatibleTypesException(
                        "Incompatible types; " + exprType.getName() + " cannot be converted to " + ret.getName());
            }
            isUnboxingAndWidening = false;
        }

        /*
         * Now actually print the cast. For casts to primitives (except boolean), we use special null-safe functions
         * (e.g. intCast()) to perform the cast.
         *
         * There is no "booleanCast()" function. However, we do try to cast to String and Boolean from PyObjects.
         *
         * There are also no special functions for the identity conversion -- e.g. "intCast(int)"
         */
        final boolean isPyUpgrade =
                ((ret.equals(boolean.class) || ret.equals(Boolean.class) || ret.equals(String.class))
                        && exprType.equals(PyObject.class));

        final boolean isPyCast = exprType != NULL_CLASS && dhqlIsAssignableFrom(PyObject.class, exprType);

        // check if cast is redundant (e.g. identity conversion or simple unboxing)
        final boolean isRedundantCast = ret.isAssignableFrom(exprType);

        // determine whether to use a straight java cast or a method call
        final boolean useCastFunction =
                (toPrimitive && !isRedundantCast && !ret.equals(boolean.class) && !ret.equals(exprType)) || isPyUpgrade;
        if (useCastFunction) {
            // Casting to a primitive, except booleans and the identity conversion.
            // Replace with a function (e.g. 'intCast(blah)' or 'doPyBooleanCast(blah)')

            /*
             * When unboxing to a wider type, do an unboxing conversion followed by a widening conversion. See table
             * 5.5-A in the JLS, at the link above.
             */
            if (isUnboxingAndWidening) {
                // Replacing the original expression with an unboxing conversion. (Then we will cast that.)
                // e.g. in "(long) myInteger", replace "myInteger" with "intCast(myInteger)", the final expression
                // will be "longCast(intCast(myInteger))".
                Assert.neqNull(unboxedExprType, "unboxedExprType");

                final String unboxingMethodName = unboxedExprType.getSimpleName() + "Cast";
                final MethodCallExpr unboxingCastExpr = new MethodCallExpr(unboxingMethodName, origExprToCast);
                unboxingCastExpr.setData(OperatorLowering.NO_ARGUMENT_CONVERSION, true);
                // Set the unboxing MethodCallExpr as the target of the original CastExpr 'n'.
                // Next, the CastExpr is replaced with another MethodCallExpr.
                n.setExpression(unboxingCastExpr);
                origExprToCast.setParentNode(unboxingCastExpr);

                Class<?> unboxingMethodCallReturnType = typeOnly(unboxingCastExpr);
                Assert.equals(unboxingMethodCallReturnType, "unboxingMethodCallReturnType", unboxedExprType,
                        "unboxedExprType"); // verify type is as expected
            }

            // Note that the handling of unboxing/widening may have changed the expression-to-cast.
            final Expression finalExprToCast = n.getExpression();

            final String castMethodName;
            if (isPyCast) {
                if (!toPrimitive) {
                    // e.g. "doStringPyCast"
                    castMethodName = "do" + targetTypeSimpleName + "PyCast";
                } else {
                    // e.g. "intPyCast"
                    castMethodName = targetTypeSimpleName + "PyCast";
                }
            } else {
                // e.g. "intCast"
                castMethodName = targetTypeSimpleName + "Cast";
            }


            final Node origParent = n.getParentNode().orElseThrow();
            final MethodCallExpr primitiveCastExpr = new MethodCallExpr(castMethodName, finalExprToCast);
            rewrittenFrom(primitiveCastExpr, n);
            if (ret.equals(unboxedExprType)) {
                // tell parser not to rewrite this method call (only needed when unboxing)
                primitiveCastExpr.setData(OperatorLowering.NO_ARGUMENT_CONVERSION, true);
            }
            replaceChildExpression(origParent, n, primitiveCastExpr);
            Class<?> primitiveCastMethodCallReturnType = primitiveCastExpr.accept(typeRecorder, args);
            // verify type is as expected:
            Assert.equals(primitiveCastMethodCallReturnType, "primitiveCastMethodCallReturnType", ret, "ret");
            return primitiveCastMethodCallReturnType;
        }

        /*
         * @formatter:off
         *
         * If we're not using an internal cast function, then the cast is either:
         *
         * - to a reference type
         * - to a primitive boolean
         * - a redundant primitive cast
         *
         * So, we will use a straight cast (e.g. '(int) blah') not a function (e.g. 'intCast(blah)')
         *
         * @formatter:on
         */

        // If the expression is anything more complex than a simple name or literal, then enclose it in parentheses to
        // ensure the order of operations is not altered.
        if (!isAssociativitySafeExpression(origExprToCast) || parenthesizedBeforeLowering(n, origExprToCast)) {
            // TODO: unclear whether this matters with AST modifications/pretty printing,
            // but it's required for compatibility w/ original 'printer' method.
            EnclosedExpr newExpr = new EnclosedExpr(origExprToCast);
            n.setExpression(newExpr);
            origExprToCast.setParentNode(newExpr);
        }

        if (args.isFullVisit()) {
            n.getExpression().accept(typeRecorder, args);
        }

        return ret;
    }

    /**
     * Returns true if you can put an "!" in front of an expression to invert the whole thing instead of part. So
     * {@code true} for {@code myMethod("some", "args"} or {@code myVar}, {@code false} for {@code a&&b}. (Because
     * {@code !myMethod("some", "args")} or {@code !myVar} work fine, but {@code !a&&b} is very different from
     * {@code !(a&&b)}.)
     *
     * @param expr The expression to check.
     * @return {@code true} if prepending a unary operator will apply the operator to the entire expression instead of
     *         just its first term.
     */
    private static boolean isAssociativitySafeExpression(Expression expr) {
        return (expr instanceof NameExpr) || (expr instanceof LiteralExpr) || (expr instanceof EnclosedExpr)
                || (expr instanceof MethodCallExpr);
    }

    // PARITY(DH-24517): keeps the parentheses a cast put around an operand before OperatorLowering, which a call never
    // needs. A cast the user wrote saw its operand as written; one the parser adds (isNull's Object cast, the Boolean
    // wrap) saw operands its type-only visits had rewritten, and those never rewrote a binary operator.
    private static boolean parenthesizedBeforeLowering(final CastExpr cast, final Expression operand) {
        if (!operand.containsData(OperatorLowering.LOWERED_FROM)) {
            return false;
        }
        return cast.containsData(TypeAttributor.TYPE)
                || operand.getData(OperatorLowering.LOWERED_FROM) instanceof BinaryExpr;
    }

    /**
     * Unboxes {@code arg}, of type {@code argType}, for a primitive parameter of type {@code paramType}: with its own
     * {@code xValue()} method, then cast to the parameter type if that is wider, so that a Deephaven null value widens
     * to the wider type's.
     */
    private static Expression unboxArgument(final Expression arg, final Class<?> argType, final Class<?> paramType) {
        final Class<?> unboxedType = TypeUtils.getUnboxedType(argType);
        final Expression unboxed = new MethodCallExpr(arg, unboxedType.getSimpleName() + "Value", new NodeList<>());
        if (unboxedType == paramType) {
            return unboxed;
        }
        return new CastExpr(
                new PrimitiveType(PrimitiveType.Primitive.valueOf(paramType.getSimpleName().toUpperCase())),
                unboxed);
    }

    @Override
    public Class<?> visit(ClassOrInterfaceType n, VisitArgs args) {
        Class<?> ret;
        final ClassOrInterfaceType scope = n.getScope().orElse(null);
        final String className = n.getNameAsString();

        // Note that we must pass a class name *excluding* generics to findClass()
        final String fullClassName = (scope != null ? scope.toString() + '.' : "") + className;

        // First and foremost: is 'n' a class name?
        if ((ret = findClass(fullClassName)) != null) {
            return ret;
        }

        // If not, 'className' should be a nested class of the scope type.
        if (scope != null) {
            Class<?> scopeClass = scope.accept(typeRecorder, args);
            if (scopeClass != null) {
                ret = findNestedClass(scopeClass, className);
                if (ret != null) {
                    n.setData(JavaSourcePrinter.PRINT_WITHOUT_TYPE_ARGUMENTS, Boolean.TRUE);
                    return ret;
                }
            }
        }

        throw new ParserResolutionFailure("Cannot find class : " + className);
    }

    @Override
    public Class<?> visit(ArrayType n, VisitArgs args) {
        Class<?> ret = n.getElementType().accept(typeRecorder, args);
        for (int i = 0; i < n.getArrayLevel(); i++) {
            ret = Array.newInstance(ret, 0).getClass();
        }

        return ret;
    }

    @Override
    public Class<?> visit(ConditionalExpr n, VisitArgs args) {
        Class<?> classA = typeByVisit(n.getThenExpr());
        Class<?> classB = typeByVisit(n.getElseExpr());
        final List<Member> thenDecided = new ArrayList<>();
        final List<Member> elseDecided = new ArrayList<>();

        if (classA == NULL_CLASS && io.deephaven.util.type.TypeUtils.getUnboxedType(classB) != null) {
            thenDecided.add(ArgumentConversion.nullConstant(TypeUtils.getUnboxedType(classB)));
            n.setThenExpr(
                    bindCreatedNames(new NameExpr("NULL_" + io.deephaven.util.type.TypeUtils.getUnboxedType(classB)
                            .getSimpleName().toUpperCase())));
            classA = typeOnly(n.getThenExpr());
        } else if (classB == NULL_CLASS && io.deephaven.util.type.TypeUtils.getUnboxedType(classA) != null) {
            elseDecided.add(ArgumentConversion.nullConstant(TypeUtils.getUnboxedType(classA)));
            n.setElseExpr(bindCreatedNames(
                    new NameExpr("NULL_" + TypeUtils.getUnboxedType(classA).getSimpleName().toUpperCase())));
            classB = typeOnly(n.getElseExpr());
        }

        if (classA == boolean.class && classB == Boolean.class) {
            thenDecided.add(ArgumentConversion.boxing(boolean.class));
            // a little hacky, but this handles the null case where it unboxes. very weird stuff
            final Expression uncastExpr = n.getThenExpr();
            final CastExpr castExpr = new CastExpr(StaticJavaParser.parseClassOrInterfaceType("Boolean"), uncastExpr);
            n.setThenExpr(castExpr);
            // fix parent in uncastExpr (it is cleared when it is replaced with the CastExpr)
            uncastExpr.setParentNode(castExpr);
        }

        if (classA == Boolean.class && classB == boolean.class) {
            elseDecided.add(ArgumentConversion.boxing(boolean.class));
            // a little hacky, but this handles the null case where it unboxes. very weird stuff
            final Expression uncastExpr = n.getElseExpr();
            final CastExpr castExpr = new CastExpr(StaticJavaParser.parseClassOrInterfaceType("Boolean"), uncastExpr);
            n.setElseExpr(castExpr);
            // fix parent in uncastExpr (it is cleared when it is replaced with the CastExpr)
            uncastExpr.setParentNode(castExpr);
        }
        checkConversion(n, ArgumentConversion.BRANCH_CONVERSIONS,
                thenDecided.isEmpty() && elseDecided.isEmpty() ? null : List.of(thenDecided, elseDecided),
                branchesChecked);

        if (args.isFullVisit()) {
            n.getCondition().accept(typeRecorder, args);
        }

        classA = n.getThenExpr().accept(typeRecorder, args);
        classB = n.getElseExpr().accept(typeRecorder, args);

        boolean isAssignableFromA = dhqlIsAssignableFrom(classA, classB);
        boolean isAssignableFromB = dhqlIsAssignableFrom(classB, classA);

        if (isAssignableFromA && isAssignableFromB) {
            return classA.isPrimitive() ? classA : classB;
        } else if (isAssignableFromA) {
            return classA;
        } else if (isAssignableFromB) {
            return classB;
        }

        throw new IncompatibleTypesException(
                "Incompatible types in condition operation not supported : " + classA + ' ' + classB);
    }

    @Override
    public Class<?> visit(EnclosedExpr n, VisitArgs args) {
        return n.getInner().accept(typeRecorder, args);
    }

    @Override
    public Class<?> visit(FieldAccessExpr n, VisitArgs args) {
        Class<?> ret; // the result type of this FieldAccessExpr (i.e. the type of the field)
        String exprString = n.toString();
        if ((ret = findClass(exprString)) != null) {
            // Before we do anything: just see if the entire expression is just a class name.
            return ret;
        }

        Expression scopeExpr = n.getScope();
        String scopeName = scopeExpr.toString();
        String fieldName = n.getNameAsString();

        // A class name can also come through as a FieldAccessExpr (*not*, as one might expect,
        // as QualifiedNameExpr or ClassOrInterfaceType).
        // So if this FieldAccessExpr is:
        // com.a.b.TheClass.field
        // then the scope -- "com.a.b.TheClass" -- is itself a FieldAccessExpr.
        //
        // Thus we can use scopeExpr.accept() to find the scope type if the scope is anything other than a class,
        // but we would recurse and eventually fail if the scope name actually is a class. Instead, we must
        // manually check whether the scope is a class.
        Class<?> scopeType;
        if (scopeExpr instanceof FieldAccessExpr
                && (scopeType = findClass(scopeName)) != null) {
            // 'scope' was a class, and we found it
        } else { // 'scope' was *not* a class; call accept() on it to find its type.
            try {
                scopeType = scopeExpr.accept(typeRecorder, args);
            } catch (RuntimeException e) {
                throw new ParserResolutionFailure("Cannot resolve scope." +
                        "\n    Expression : " + exprString +
                        "\n    Scope      : " + scopeExpr +
                        "\n    Field Name : " + fieldName, e);
            }
            Assert.neqNull(scopeType, "scopeType");
        }

        if (scopeType.isArray() && fieldName.equals("length")) {
            // We need special handling for arrays -- see the note in the javadocs for Class.getField():
            // "If this Class object represents an array type, then this method
            // does not find the length field of the array type."
            ret = Integer.TYPE;
        } else {
            // If it's not an array, first check whether the 'field' is actually just the name of
            // a nested class.
            ret = findNestedClass(scopeType, fieldName);

            // If it wasn't a nested class, then it should be an actual field.
            if (ret == null) {
                try {
                    // For Python object, the type of the field is PyObject by default, the actual data type if
                    // primitive will only be known at runtime
                    if (scopeType == PyObject.class || PyCallableWrapper.class.isAssignableFrom(scopeType)) {
                        ret = PyObject.class;
                    } else {
                        ret = scopeType.getField(fieldName).getType();
                    }
                } catch (NoSuchFieldException e) {
                    // And if we still can't find the field, we have a problem.
                    throw new ParserResolutionFailure("Cannot resolve field name." +
                            "\n    Expression : " + exprString +
                            "\n    Scope      : " + scopeExpr +
                            "\n    Scope Type : " + scopeType.getCanonicalName() +
                            "\n    Field Name : " + fieldName, e);
                }
            }
        }

        if (ret == PyObject.class) {
            // This is a direct field access on a Python object which is wrapped in PyObject.class
            // and must be accessed through PyObject.getAttribute() method
            final NodeList<Expression> getAttributeArgs = new NodeList<>();
            getAttributeArgs.add(new StringLiteralExpr(n.getNameAsString()));

            // replace the field access with the getAttribute() call
            // we do not need to visit() (since we already visited the scope), but record the call for the formula
            // validator, as a visit would
            final MethodCallExpr pyGetAttributeMethodCall =
                    new MethodCallExpr(n.getScope(), GET_ATTRIBUTE_METHOD_NAME, getAttributeArgs);
            formulaMethodInvocations.add(overloadResolver.resolveMethod(scopeType, GET_ATTRIBUTE_METHOD_NAME,
                    new Class<?>[] {String.class}, new Class<?>[1][]));
            replaceChildExpression(
                    n.getParentNode().orElseThrow(),
                    n,
                    pyGetAttributeMethodCall);
        }
        return ret;
    }

    // ---------- LITERALS: ----------

    @Override
    public Class<?> visit(CharLiteralExpr n, VisitArgs args) {
        return char.class;
    }

    @Override
    public Class<?> visit(DoubleLiteralExpr n, VisitArgs args) {
        String value = n.getValue();
        if (Character.toLowerCase(value.charAt(value.length() - 1)) == 'f') {
            return float.class;
        }

        return double.class;
    }

    @Override
    public Class<?> visit(IntegerLiteralExpr n, VisitArgs args) {
        String origValue = n.getValue();

        /*
         * In java, you can't compile if your code contains an integer literal that's too big to fit in an int. You'd
         * need to add an "L" to the end, to indicate that it's a long.
         *
         * But in the engine, we assume you don't mind extra precision and just want your query to work, so when an
         * 'integer' literal is too big to fit in an int, we automatically add on the "L" to promote the literal from an
         * int to a long.
         *
         * Also, note that the 'x' and 'b' for hexadecimal/binary literals are _not_ case-sensitive.
         */

        final long longValue = parseIntegerLiteral(origValue);

        if (longValue < Integer.MIN_VALUE || longValue > Integer.MAX_VALUE) {
            LongLiteralExpr newExpr = new LongLiteralExpr(origValue + 'L');
            replaceChildExpression(n.getParentNode().orElseThrow(), n, newExpr);
            return newExpr.accept(typeRecorder, args);
        }

        return int.class;
    }

    @Override
    public Class<?> visit(LongLiteralExpr n, VisitArgs args) {
        final String origValue = n.getValue();
        // The value is not needed, so only the literal's form is checked. A hexadecimal or binary long literal is a
        // 64-bit pattern, so 0xFFFFFFFFFFFFFFFFL is -1L, which Long.parseLong rejects as out of range.
        integerLiteralRadix(origValue.substring(0, origValue.length() - 1));

        return long.class;
    }

    @Override
    public Class<?> visit(StringLiteralExpr n, VisitArgs args) {
        return String.class;
    }

    @Override
    public Class<?> visit(BooleanLiteralExpr n, VisitArgs args) {
        return boolean.class;
    }

    @Override
    public Class<?> visit(NullLiteralExpr n, VisitArgs args) {
        return NULL_CLASS;
    }

    // ---------- MISC: ----------

    /** A type node for the class named {@code canonicalName}, qualified so that no column or import shadows it. */
    private static ClassOrInterfaceType classType(final String canonicalName) {
        ClassOrInterfaceType type = null;
        for (final String part : canonicalName.split("\\.")) {
            type = new ClassOrInterfaceType(type, part);
        }
        return type;
    }

    @Override
    public Class<?> visit(MethodCallExpr n, VisitArgs args) {
        if (n.containsData(OperatorLowering.LOWERED_FROM)
                && n.getData(OperatorLowering.LOWERED_FROM) instanceof BinaryExpr) {
            // PARITY(DH-24517): as visit(BinaryExpr) did before OperatorLowering, visit the operands first, so their
            // methods are recorded and their rewrites done before the call's; a type-only visit stops there, as the
            // operator was not yet a call.
            for (final Expression operand : List.copyOf(n.getArguments())) {
                typeByVisit(operand);
            }
            if (!args.isFullVisit()) {
                return ((Method) n.getData(TypeAttributor.MEMBER)).getReturnType();
            }
        }

        // A query-scope variable holding a box is read as its primitive; cast it back to its box to call a method on
        // it. A cast records no method invocation, and its type name cannot be shadowed by a column.
        if (n.getScope().isPresent()) {
            final Expression receiver = n.getScope().get();
            Expression inner = receiver;
            while (inner.isEnclosedExpr()) {
                inner = inner.asEnclosedExpr().getInner();
            }
            List<Member> receiverDecided = null;
            if (inner.isNameExpr()) {
                final String name = inner.asNameExpr().getNameAsString();
                final Class<?> type = variables.get(name);
                if (type != null && type.isPrimitive() && queryScopeVariables.containsKey(name)
                        && !columnVariables.contains(name)) {
                    receiverDecided = List.of(ArgumentConversion.boxing(type));
                    receiver.replace(new DummyExpr());
                    n.setScope(new EnclosedExpr(
                            new CastExpr(classType(TypeUtils.getBoxedType(type).getCanonicalName()), inner)));
                }
            }
            checkConversion(n, ArgumentConversion.RECEIVER_CONVERSION, receiverDecided, receiversChecked);
        }

        if (n.getScope().filter(sc -> sc instanceof CastExpr).isPresent()) {
            // resolving a cast may rewrite it into a method call; a cast that remains binds less tightly than member
            // access, so as a scope it needs parentheses. A cast TypeAttributor recorded a cast function for becomes
            // that function's call when it is visited.
            getTypeWithCaching(n.getScope().get());
            final Expression scope = n.getScope().get();
            if (scope instanceof CastExpr && !scope.containsData(TypeAttributor.MEMBER)) {
                final EnclosedExpr enclosedScope = new EnclosedExpr(scope);
                n.setScope(enclosedScope);
                scope.setParentNode(enclosedScope);
            }
        }

        // the scope gets a full visit even when the call does not
        final Class<?> scopeType = n.getScope().map(sc -> sc.accept(typeRecorder, VisitArgs.FULL)).orElse(null);

        final Expression[] argExpressions = getExpressionsArray(n.getArguments());

        Class<?>[] expressionTypes = visitArguments(argExpressions, VisitArgs.TYPE_ONLY);

        // A null test on a numeric or Character box casts it to Object, binding isNull(T) rather than unboxing into
        // isNull(int), which would throw on a null box. isNull(T) still treats a box holding its type's null value as
        // null. Boolean has no primitive isNull.
        if (n.getScope().isEmpty() && "isNull".equals(n.getNameAsString()) && argExpressions.length == 1
                && TypeUtils.isBoxedType(expressionTypes[0]) && expressionTypes[0] != Boolean.class) {
            argExpressions[0].replace(new DummyExpr());
            argExpressions[0] = new CastExpr(classType("java.lang.Object"), argExpressions[0]);
            expressionTypes[0] = Object.class;
        }

        final Class<?>[][] typeArguments = getTypeArguments(argExpressions);

        final String methodName = n.getNameAsString();
        final Method method;
        if (n.containsData(TypeAttributor.MEMBER)) {
            // the user's call or a lowered one, bound by TypeAttributor; under verifyAstChanges also resolved by name,
            // for checkTypes to compare. A call the visit creates is resolved by name.
            method = (Method) n.getData(TypeAttributor.MEMBER);
            if (VERIFY_AST_CHANGES) {
                recordMember(n, overloadResolver.resolveMethod(scopeType, methodName, expressionTypes, typeArguments));
            }
        } else {
            method = overloadResolver.resolveMethod(scopeType, methodName, expressionTypes, typeArguments);
            recordMember(n, method);
        }

        // TODO: we can swap out method calls for better ones here, e.g. python functions to Java ones, or
        // replacing boxed stuff with primitives (e.g. DateTime methods), etc.
        // if(methodToOptimizerMap.containsKey(method)) {
        // methodToOptimizerMap.get(method).apply(n, printer);
        // }

        final Class<?>[] argumentTypes = method.getParameterTypes();
        final Expression[] convertedArgExpressions;

        // now do some parameter conversions...
        if (!n.containsData(OperatorLowering.NO_ARGUMENT_CONVERSION)) {
            convertedArgExpressions =
                    convertParameters(n, method, argumentTypes, expressionTypes, typeArguments, argExpressions);
        } else {
            convertedArgExpressions = argExpressions;
        }
        n.setArguments(NodeList.nodeList(convertedArgExpressions));

        if (OverloadResolver.isPotentialImplicitCall(methodName, method.getDeclaringClass())) {
            // TODO: DH-20402: figure out how to handle this better
            formulaMethodInvocations.setUsedImplicitCall();
            if (scopeType == null) { // python func call or Groovy closure call
                /*
                 * @formatter:off
                 * python func call
                 * 1. the func is defined at the main module level and already wrapped in CallableWrapper
                 * 2. the func will be called via CallableWrapper.call() method
                 * @formatter:on
                 */
                final MethodCallExpr callMethodCall =
                        new MethodCallExpr(bindCreatedNames(n.getNameAsExpression()), "call", n.getArguments());

                callMethodCall.setData(QueryLanguageParserDataKeys.PY_CALLABLE_DETAILS,
                        new PyCallableDetails(methodName, n.containsData(PythonCallPass.VECTORIZED)));

                if (PyCallableWrapper.class.isAssignableFrom(method.getDeclaringClass())) {
                    final Optional<Class<?>> optionalRetType = pyCallableReturnType(callMethodCall);
                    if (optionalRetType.isPresent()) {
                        Class<?> retType = optionalRetType.get();
                        final Optional<CastExpr> optionalCastExpr =
                                makeCastExpressionForPyCallable(retType, callMethodCall);
                        if (optionalCastExpr.isPresent()) {
                            final CastExpr castExpr = optionalCastExpr.get();
                            final Node parent = n.getParentNode().orElseThrow();
                            // a cast binds less tightly than member access and indexing
                            final Expression replacement = isScopeOrIndexedArray(parent, n)
                                    ? new EnclosedExpr(castExpr)
                                    : castExpr;
                            replaceChildExpression(parent, n, replacement);
                            return replacement.accept(typeRecorder, args);
                        }
                    }
                }
                replaceChildExpression(
                        n.getParentNode().orElseThrow(),
                        n,
                        callMethodCall);

                return callMethodCall.accept(typeRecorder, args);
            } else {
                /*
                 * @formatter:off
                 * python method call
                 * 1. need to reference the method with PyObject.getAttribute();
                 * 2. wrap the method reference in CallableWrapper()
                 * 3. the method will be called via CallableWrapper.call()
                 *
                 * So we are going from:
                 * 'myPyObj.myPyMethod(a, b, c)'
                 * to:
                 * '(new io.deephaven.engine.util.PyCallableWrapper(myPyObj.getAttribute("myPyMethod"))).call(a, b, c)'
                 *
                 * @formatter:on
                 */

                final boolean isExplicitCall = methodName.equals("call")
                        || PyObject.class.isAssignableFrom(scopeType) && methodName.equals(GET_ATTRIBUTE_METHOD_NAME);

                final Expression scopeExpr = n.getScope().orElseThrow();
                if (!isExplicitCall) {
                    final MethodCallExpr getAttributeCall = new MethodCallExpr(
                            scopeExpr,
                            GET_ATTRIBUTE_METHOD_NAME,
                            NodeList.nodeList(new StringLiteralExpr(methodName)));

                    final ObjectCreationExpr newPyCallableExpr = new ObjectCreationExpr(
                            null,
                            StaticJavaParser.parseClassOrInterfaceType(pyCallableWrapperImplName),
                            NodeList.nodeList(getAttributeCall));

                    final MethodCallExpr callMethodCall = new MethodCallExpr(
                            new EnclosedExpr(newPyCallableExpr),
                            "call",
                            n.getArguments());

                    callMethodCall.setData(QueryLanguageParserDataKeys.PY_CALLABLE_DETAILS,
                            new PyCallableDetails(methodName, false));

                    // Replace the original method call we were visit()ing with the new one
                    replaceChildExpression(
                            n.getParentNode().orElseThrow(),
                            n,
                            callMethodCall);

                    // Determine return type by visiting the new method call
                    return callMethodCall.accept(typeRecorder, args);
                }
            }
        } else { // Groovy or Java method call (or explicit python call)
            formulaMethodInvocations.add(method);
        }

        final Class<?>[] argTypes = visitArguments(convertedArgExpressions, args);

        if (scopeType != null && PyCallableWrapper.class.isAssignableFrom(scopeType)) {
            verifyPyCallableArguments(n, argTypes);
            // PythonCallPass decided vectorization on the expression as written
            final PyCallableDetails details = n.containsData(QueryLanguageParserDataKeys.PY_CALLABLE_DETAILS)
                    ? n.getData(QueryLanguageParserDataKeys.PY_CALLABLE_DETAILS)
                    : null;
            if (details != null && details.vectorized) {
                prepareVectorizationArgs(n, convertedArgExpressions, argTypes,
                        (PyCallableWrapper) queryScopeVariables.get(details.pythonMethodName));
            }
        }

        return overloadResolver.inferReturnType(scopeType, n.getScope().orElse(null), method, expressionTypes,
                typeArguments);
    }

    private void verifyPyCallableArguments(@NotNull MethodCallExpr n, @NotNull Class<?>[] argTypes) {
        final String invokedMethodName = n.getNameAsString();

        if (GET_ATTRIBUTE_METHOD_NAME.equals(invokedMethodName)) {
            // Currently Python UDF handling is only supported for top module level function(callable) calls.
            // The getAttribute() calls which is needed to support Python method calls, which is beyond the scope of
            // current implementation. So we are skipping the argument verification for getAttribute() calls.
            return;
        }
        if (!n.containsData(QueryLanguageParserDataKeys.PY_CALLABLE_DETAILS)) {
            return;
        }
        final PyCallableDetails pyCallableDetails = n.getData(QueryLanguageParserDataKeys.PY_CALLABLE_DETAILS);
        final String pyMethodName = pyCallableDetails.pythonMethodName;
        final Object methodVar = queryScopeVariables.get(pyMethodName);
        if (!(methodVar instanceof PyCallableWrapper)) {
            return;
        }
        final PyCallableWrapper pyCallableWrapper = (PyCallableWrapper) methodVar;
        pyCallableWrapper.parseSignature();
        pyCallableWrapper.verifyArguments(argTypes);
    }

    // Whether child is parent's receiver or field scope, or the array parent indexes.
    private static boolean isScopeOrIndexedArray(final Node parent, final Expression child) {
        return parent instanceof MethodCallExpr && ((MethodCallExpr) parent).getScope().orElse(null) == child
                || parent instanceof FieldAccessExpr && ((FieldAccessExpr) parent).getScope() == child
                || parent instanceof ArrayAccessExpr && ((ArrayAccessExpr) parent).getName() == child;
    }

    private Optional<CastExpr> makeCastExpressionForPyCallable(Class<?> retType, MethodCallExpr callMethodCall) {
        if (retType.isPrimitive()) {
            return Optional.of(new CastExpr(
                    new PrimitiveType(PrimitiveType.Primitive
                            .valueOf(retType.getSimpleName().toUpperCase())),
                    callMethodCall));
        } else if (retType.getComponentType() != null) {
            final Class<?> componentType = retType.getComponentType();
            if (componentType.isPrimitive()) {
                ArrayType arrayType;
                if (componentType == boolean.class) {
                    arrayType = new ArrayType(StaticJavaParser.parseClassOrInterfaceType("java.lang.Boolean"));
                } else {
                    arrayType = new ArrayType(new PrimitiveType(PrimitiveType.Primitive
                            .valueOf(retType.getComponentType().getSimpleName().toUpperCase())));
                }
                return Optional.of(new CastExpr(arrayType, callMethodCall));
            } else if (retType.getComponentType() == String.class || retType.getComponentType() == Boolean.class
                    || retType.getComponentType() == Instant.class) {
                ArrayType arrayType =
                        new ArrayType(
                                StaticJavaParser.parseClassOrInterfaceType(retType.getComponentType().getSimpleName()));
                return Optional.of(new CastExpr(arrayType, callMethodCall));
            }
        } else if (retType == Boolean.class) {
            return Optional
                    .of(new CastExpr(StaticJavaParser.parseClassOrInterfaceType("java.lang.Boolean"), callMethodCall));
        } else if (retType == String.class) {
            return Optional
                    .of(new CastExpr(StaticJavaParser.parseClassOrInterfaceType("java.lang.String"), callMethodCall));
        } else if (retType == Instant.class) {
            return Optional
                    .of(new CastExpr(StaticJavaParser.parseClassOrInterfaceType("java.time.Instant"), callMethodCall));
        }

        return Optional.empty();
    }

    private Optional<Class<?>> pyCallableReturnType(@NotNull MethodCallExpr n) {
        final PyCallableDetails pyCallableDetails = n.getData(QueryLanguageParserDataKeys.PY_CALLABLE_DETAILS);
        final String pyMethodName = pyCallableDetails.pythonMethodName;
        final Object paramValueRaw = queryScopeVariables.get(pyMethodName);
        if (!(paramValueRaw instanceof PyCallableWrapper)) {
            return Optional.empty();
        }
        final PyCallableWrapper pyCallableWrapper = (PyCallableWrapper) paramValueRaw;
        pyCallableWrapper.parseSignature();
        return Optional.ofNullable(pyCallableWrapper.getSignature().getReturnType());
    }

    @NotNull
    private static Expression[] getExpressionsArray(final NodeList<Expression> exprNodeList) {
        return exprNodeList == null ? new Expression[0]
                : exprNodeList.toArray(new Expression[0]);
    }

    private void prepareVectorizationArgs(
            MethodCallExpr n,
            Expression[] expressions,
            Class<?>[] argTypes,
            PyCallableWrapper pyCallableWrapper) {
        if (pyCallableWrapper.getSignature().getParameters().size() != expressions.length) {
            throw new PythonCallVectorizationFailure("Python function argument count mismatch: " + n + " "
                    + pyCallableWrapper.getSignature().getParameters().size() + " vs. " + expressions.length);
        }

        pyCallableWrapper.initializeChunkArguments();
        for (int i = 0; i < expressions.length; i++) {
            if (expressions[i] instanceof LiteralExpr) {
                addLiteralArg(expressions[i], argTypes[i], pyCallableWrapper);
            } else if (expressions[i] instanceof NameExpr) {
                String name = expressions[i].asNameExpr().getNameAsString();
                if (columnVariables.contains(name)) {
                    // A column name or one of the special variables
                    pyCallableWrapper.addChunkArgument(new ColumnChunkArgument(name, argTypes[i]));
                } else if (queryScopeVariables.containsKey(name)) {
                    pyCallableWrapper.addChunkArgument(
                            new ConstantChunkArgument(queryScopeVariables.get(name), argTypes[i]));
                } else {
                    throw new IllegalStateException("Vectorizability check could not find variable by name: " + name);
                }
            } else {
                throw new IllegalStateException("Vectorizability check failed: " + n);
            }
        }
    }

    private void addLiteralArg(Expression expression, Class<?> argType, PyCallableWrapper pyCallableWrapper) {
        if (argType == long.class) {
            pyCallableWrapper
                    .addChunkArgument(new ConstantChunkArgument(((LongLiteralExpr) expression).asNumber().longValue(),
                            long.class));
        } else if (argType == int.class) {
            pyCallableWrapper.addChunkArgument(
                    new ConstantChunkArgument(((IntegerLiteralExpr) expression).asNumber().intValue(), int.class));
        } else if (argType == boolean.class) {
            pyCallableWrapper.addChunkArgument(
                    new ConstantChunkArgument(((BooleanLiteralExpr) expression).getValue(), boolean.class));
        } else if (argType == String.class) {
            pyCallableWrapper.addChunkArgument(
                    new ConstantChunkArgument(((StringLiteralExpr) expression).getValue(), String.class));
        } else if (argType == float.class) {
            pyCallableWrapper.addChunkArgument(
                    new ConstantChunkArgument(
                            Float.parseFloat(((DoubleLiteralExpr) expression).getValue().replace("_", "")),
                            float.class));
        } else if (argType == double.class) {
            pyCallableWrapper.addChunkArgument(
                    new ConstantChunkArgument(((DoubleLiteralExpr) expression).asDouble(), double.class));
        } else if (argType == NULL_CLASS) {
            pyCallableWrapper.addChunkArgument(new ConstantChunkArgument(null, NULL_CLASS));
        } else if (argType == char.class) {
            pyCallableWrapper
                    .addChunkArgument(new ConstantChunkArgument(((CharLiteralExpr) expression).getValue(), char.class));
        } else {
            throw new IllegalStateException("Unrecognized literal expression type: " + argType);
        }
    }

    @SuppressWarnings("unused")
    private static boolean isSafelyCoerceable(Class<?> expressionType, Class<?> aClass) {
        // TODO (core#709): numba does appear to check for type coercing at runtime, though no explicit rules exist
        // also the dh_vectorize is type-blind for now and simply calls the wrapped function with the provided data.
        return true;
    }

    @Override
    public Class<?> visit(ExpressionStmt n, VisitArgs args) {
        return n.getExpression().accept(typeRecorder, args);
    }

    @Override
    public Class<?> visit(ObjectCreationExpr n, VisitArgs args) {
        if (n.getAnonymousClassBody().isPresent()) {
            throw new UnsupportedOperationException("Anonymous classes are not supported: " + n);
        }
        if (n.getScope().isPresent()) {
            throw new UnsupportedOperationException(
                    "Creating an inner class instance from an outer instance is not supported: " + n);
        }
        final Class<?> ret = n.getType().accept(typeRecorder, args);

        Expression[] expressions = getExpressionsArray(n.getArguments());

        final Class<?>[] expressionTypes = visitArguments(expressions, VisitArgs.TYPE_ONLY);

        final Class<?>[][] typeArguments = getTypeArguments(expressions);

        final Constructor<?> constructor;
        if (n.containsData(TypeAttributor.MEMBER)) {
            // bound by TypeAttributor; under verifyAstChanges also resolved, for checkTypes to compare
            constructor = (Constructor<?>) n.getData(TypeAttributor.MEMBER);
            if (VERIFY_AST_CHANGES) {
                recordMember(n, overloadResolver.resolveConstructor(ret, expressionTypes, typeArguments));
            }
        } else {
            constructor = overloadResolver.resolveConstructor(ret, expressionTypes, typeArguments);
            recordMember(n, constructor);
        }
        formulaMethodInvocations.add(constructor);

        final Class<?>[] argumentTypes = constructor.getParameterTypes();

        // now do some parameter conversions...

        expressions = convertParameters(n, constructor, argumentTypes, expressionTypes, typeArguments, expressions);
        n.setArguments(NodeList.nodeList(expressions));

        if (args.isFullVisit()) {
            visitArguments(expressions, args);
        }

        return ret;
    }

    @Override
    public Class<?> visit(ArrayCreationExpr n, VisitArgs args) {
        Class<?> ret = n.getElementType().accept(typeRecorder, args);

        for (ArrayCreationLevel dim : n.getLevels()) {
            dim.accept(typeRecorder, args);
            ret = Array.newInstance(ret, 0).getClass();
        }

        n.getInitializer().ifPresent(init -> init.accept(typeRecorder, args));
        return ret;
    }

    @Override
    public Class<?> visit(ArrayInitializerExpr n, VisitArgs args) {
        for (final Expression value : n.getValues()) {
            value.accept(typeRecorder, args);
        }

        // return null; the type is determined from the parent ArrayCreationExpr
        return null;
    }

    @Override
    public Class<?> visit(ClassExpr n, VisitArgs args) {
        Class<?> type = n.getType().accept(typeRecorder, args);
        // noinspection ClassGetClass
        return type.getClass();
    }

    // ---------- METHOD REFERENCES: ----------

    @Override
    public Class<?> visit(TypeExpr n, VisitArgs args) {
        throw new UnsupportedOperationException("TypeExpr Operation not supported");
        // return n.getType().accept(typeRecorder,args);
    }

    @Override
    public Class<?> visit(MethodReferenceExpr n, VisitArgs args) {
        throw new UnsupportedOperationException("MethodReferenceExpr Operation not supported");

        // Expression scope = n.getScope();
        // Class scopeType = scope.accept(typeRecorder,args);
        //
        // String methodName = n.getIdentifier();
        //
        // /*
        // NOTE: I believe the big problem here is knowing how many arguments to expect the referenced method to take.
        // Seems like we'll have to search parent nodes to find the context in which this method reference is used
        // */
        //
        // Method[] possibleReferredMethods = Stream
        // .of(scopeType.getMethods())
        // .filter((method) -> method.getName().equals(methodName))
        // .toArray(Method[]::new);
        //
        // if(n.getParentNode() instanceof MethodCallExpr) {
        // MethodCallExpr parent = (MethodCallExpr) n.getParentNode();
        // int argIndex = parent.getArgs().indexOf(n);
        //
        // Class parentScope = (Class) parent.getData();
        //
        // // Possible methods to which this MethodReferenceExpr is an argument
        // Method[] candidateCalledMethods =
        // // Get all possible methods
        // (parentScope == null
        // ? staticImports.stream().map(Class::getDeclaredMethods).map(Stream::of).flatMap(Function.identity())
        // : Stream.of(parentScope.getMethods())
        // )
        // .filter((m) -> m.getParameterCount() == parent.getArgs().size()) // filter based on argument count
        // .filter((m) -> m.getName().equals(methodName)) // filter based on name
        // .toArray(Method[]::new);
        //
        // StringBuilder tempPrinter = new StringBuilder();
        // new MethodCallExpr(parent.getScope(), parent).ac
        // // .filter((m) -> m.getParameterTypes()[argIndex].dhqlIsAssignableFrom())
        //
        // // so, have to find out what kind of argument we need,
        // // and what kind of return types [scope]::[methodName] could possibly
        // // provide.
        // }
        //
        //
        //
        // // Also...what to do with the type parameters? n.getTypeParameters()?
        //
        // /* If the method identifier is 'new' (and the scope type has a public constructor),
        // then the return type is an instance of this object */
        //
        // if(methodName.equals("new")) {
        // if (Stream
        // .of(scopeType.getConstructors())
        // .filter((c) -> (c.getModifiers() | Modifier.PUBLIC) > 0)
        // .count() > 0) {
        // printer.append("::");
        // printer.append("new");
        // return scopeType;
        // }
        // throw new RuntimeException("No public constructor available: " + n);
        // }
        //
        // Method m = Stream.of(scopeType.getMethods())
        // .filter((method) -> method.getName().equals(methodName))
        // .collect(Collectors.toMap(Method::getName, Function.identity()))
        // .get(methodName);
        //
        // if(m == null) {
        // throw new RuntimeException("Could not find method \"" + methodName + "\": " + n.toString());
        // } else {
        // printer.append("::");
        // printer.append(n.getIdentifier());
        // return m.getReturnType();
        // }
    }

    // ---------- UNSUPPORTED: ----------

    @Override
    public Class<?> visit(AnnotationDeclaration n, VisitArgs args) {
        throw new UnsupportedOperationException("AnnotationDeclaration Operation not supported!");
    }

    @Override
    public Class<?> visit(AnnotationMemberDeclaration n, VisitArgs args) {
        throw new UnsupportedOperationException("AnnotationMemberDeclaration Operation not supported!");
    }

    @Override
    public Class<?> visit(AssertStmt n, VisitArgs args) {
        throw new UnsupportedOperationException("AssertStmt Operation not supported!");
    }

    @Override
    public Class<?> visit(AssignExpr n, VisitArgs args) {
        throw new UnsupportedOperationException("AssignExpr Operation not supported!");
    }

    @Override
    public Class<?> visit(BlockComment n, VisitArgs args) {
        throw new UnsupportedOperationException("BlockComment Operation not supported!");
    }

    @Override
    public Class<?> visit(BlockStmt n, VisitArgs args) {
        throw new UnsupportedOperationException("BlockStmt Operation not supported!");
    }

    @Override
    public Class<?> visit(BreakStmt n, VisitArgs args) {
        throw new UnsupportedOperationException("BreakStmt Operation not supported!");
    }

    @Override
    public Class<?> visit(CatchClause n, VisitArgs args) {
        throw new UnsupportedOperationException("CatchClause Operation not supported!");
    }

    @Override
    public Class<?> visit(ClassOrInterfaceDeclaration n, VisitArgs args) {
        throw new UnsupportedOperationException("ClassOrInterfaceDeclaration Operation not supported!");
    }

    @Override
    public Class<?> visit(CompilationUnit n, VisitArgs args) {
        throw new UnsupportedOperationException("CompilationUnit Operation not supported!");
    }

    @Override
    public Class<?> visit(ConstructorDeclaration n, VisitArgs args) {
        throw new UnsupportedOperationException("ConstructorDeclaration Operation not supported!");
    }

    @Override
    public Class<?> visit(ContinueStmt n, VisitArgs args) {
        throw new UnsupportedOperationException("ContinueStmt Operation not supported!");
    }

    @Override
    public Class<?> visit(DoStmt n, VisitArgs args) {
        throw new UnsupportedOperationException("DoStmt Operation not supported!");
    }

    @Override
    public Class<?> visit(EmptyStmt n, VisitArgs args) {
        throw new UnsupportedOperationException("EmptyStmt Operation not supported!");
    }

    @Override
    public Class<?> visit(EnumConstantDeclaration n, VisitArgs args) {
        throw new UnsupportedOperationException("EnumConstantDeclaration Operation not supported!");
    }

    @Override
    public Class<?> visit(EnumDeclaration n, VisitArgs args) {
        throw new UnsupportedOperationException("EnumDeclaration Operation not supported!");
    }

    @Override
    public Class<?> visit(ExplicitConstructorInvocationStmt n, VisitArgs args) {
        throw new UnsupportedOperationException("ExplicitConstructorInvocationStmt Operation not supported!");
    }

    @Override
    public Class<?> visit(FieldDeclaration n, VisitArgs args) {
        throw new UnsupportedOperationException("FieldDeclaration Operation not supported!");
    }

    @Override
    public Class<?> visit(ForStmt n, VisitArgs args) {
        throw new UnsupportedOperationException("ForStmt Operation not supported!");
    }

    @Override
    public Class<?> visit(IfStmt n, VisitArgs args) {
        throw new UnsupportedOperationException("IfStmt Operation not supported!");
    }

    @Override
    public Class<?> visit(ImportDeclaration n, VisitArgs args) {
        throw new UnsupportedOperationException("ImportDeclaration Operation not supported!");
    }

    @Override
    public Class<?> visit(InitializerDeclaration n, VisitArgs args) {
        throw new UnsupportedOperationException("InitializerDeclaration Operation not supported!");
    }

    @Override
    public Class<?> visit(InstanceOfExpr n, VisitArgs args) {
        throw new UnsupportedOperationException("InstanceOfExpr Operation not supported!");
    }

    @Override
    public Class<?> visit(TraditionalJavadocComment n, VisitArgs args) {
        throw new UnsupportedOperationException("TraditionalJavadocComment Operation not supported!");
    }

    @Override
    public Class<?> visit(MarkdownComment n, VisitArgs args) {
        throw new UnsupportedOperationException("MarkdownComment Operation not supported!");
    }

    @Override
    public Class<?> visit(LabeledStmt n, VisitArgs args) {
        throw new UnsupportedOperationException("LabeledStmt Operation not supported!");
    }

    @Override
    public Class<?> visit(LambdaExpr n, VisitArgs args) {
        throw new UnsupportedOperationException("LambdaExpr Operation not supported!");
    }

    @Override
    public Class<?> visit(LineComment n, VisitArgs args) {
        throw new UnsupportedOperationException("LineComment Operation not supported!");
    }

    @Override
    public Class<?> visit(MarkerAnnotationExpr n, VisitArgs args) {
        throw new UnsupportedOperationException("MarkerAnnotationExpr Operation not supported!");
    }

    @Override
    public Class<?> visit(MemberValuePair n, VisitArgs args) {
        throw new UnsupportedOperationException("MemberValuePair Operation not supported!");
    }

    @Override
    public Class<?> visit(MethodDeclaration n, VisitArgs args) {
        throw new UnsupportedOperationException("MethodDeclaration Operation not supported!");
    }

    @Override
    public Class<?> visit(NormalAnnotationExpr n, VisitArgs args) {
        throw new UnsupportedOperationException("NormalAnnotationExpr Operation not supported!");
    }

    @Override
    public Class<?> visit(PackageDeclaration n, VisitArgs args) {
        throw new UnsupportedOperationException("PackageDeclaration Operation not supported!");
    }

    @Override
    public Class<?> visit(Parameter n, VisitArgs args) {
        throw new UnsupportedOperationException("Parameter Operation not supported!");
    }

    @Override
    public Class<?> visit(ReturnStmt n, VisitArgs args) {
        throw new UnsupportedOperationException("ReturnStmt Operation not supported!");
    }

    @Override
    public Class<?> visit(SingleMemberAnnotationExpr n, VisitArgs args) {
        throw new UnsupportedOperationException("SingleMemberAnnotationExpr Operation not supported!");
    }

    @Override
    public Class<?> visit(SuperExpr n, VisitArgs args) {
        throw new UnsupportedOperationException("SuperExpr Operation not supported!");
    }

    @Override
    public Class<?> visit(SwitchStmt n, VisitArgs args) {
        throw new UnsupportedOperationException("SwitchStmt Operation not supported!");
    }

    @Override
    public Class<?> visit(SynchronizedStmt n, VisitArgs args) {
        throw new UnsupportedOperationException("SynchronizedStmt Operation not supported!");
    }

    @Override
    public Class<?> visit(ThisExpr n, VisitArgs args) {
        throw new UnsupportedOperationException("ThisExpr Operation not supported!");
    }

    @Override
    public Class<?> visit(ThrowStmt n, VisitArgs args) {
        throw new UnsupportedOperationException("ThrowStmt Operation not supported!");
    }

    @Override
    public Class<?> visit(TryStmt n, VisitArgs args) {
        throw new UnsupportedOperationException("TryStmt Operation not supported!");
    }

    @Override
    public Class<?> visit(TypeParameter n, VisitArgs args) {
        throw new UnsupportedOperationException("TypeParameter Operation not supported!");
    }

    @Override
    public Class<?> visit(VariableDeclarationExpr n, VisitArgs args) {
        throw new UnsupportedOperationException("VariableDeclarationExpr Operation not supported!");
    }

    @Override
    public Class<?> visit(VariableDeclarator n, VisitArgs args) {
        throw new UnsupportedOperationException("VariableDeclarator Operation not supported!");
    }

    @Override
    public Class<?> visit(VoidType n, VisitArgs args) {
        throw new UnsupportedOperationException("VoidType Operation not supported!");
    }

    @Override
    public Class<?> visit(WhileStmt n, VisitArgs args) {
        throw new UnsupportedOperationException("WhileStmt Operation not supported!");
    }

    @Override
    public Class<?> visit(WildcardType n, VisitArgs args) {
        throw new UnsupportedOperationException("WildcardType Operation not supported!");
    }

    public static class VisitArgs {
        /** A visit that only needs the node's type; some rewrites wait for the full visit. */
        public static final VisitArgs TYPE_ONLY = new VisitArgs(false);
        /** A visit that also makes the rewrites a type-only visit skips. */
        public static final VisitArgs FULL = new VisitArgs(true);

        private final boolean fullVisit;

        private VisitArgs(boolean fullVisit) {
            this.fullVisit = fullVisit;
        }

        public boolean isFullVisit() {
            return fullVisit;
        }
    }

    /**
     * These are {@link DataKey DataKeys} used for internal data that control the QueryLanguageParser's behavior.
     */
    private static class QueryLanguageParserDataKeys {
        /**
         * This key is used to store the {@link PyCallableDetails} for a Python method that has been transformed into a
         * more complex expression. For example, {@code myPyObj.myPyMethod()} will be transformed into
         * {@code (new io.deephaven.engine.table.impl.lang.PyCallableWrapperDummyImpl(myPyObject.getAttribute("myPyMethod"))).call()},
         * and the EnclosedExpr used as the scope of the {@code call()} method will have a {@code PyCallableDetails}
         * with {@code "myPyMethod"} as its {@link PyCallableDetails#pythonMethodName}.
         */
        private static final DataKey<PyCallableDetails> PY_CALLABLE_DETAILS = new DataKey<>() {};
    }

    /**
     * Stores information on Python method calls that have been transformed by the language parser.
     */
    private static class PyCallableDetails {

        @NotNull
        private final String pythonMethodName;
        /** Whether {@link PythonCallPass} decided the call runs vectorized. */
        private final boolean vectorized;

        private PyCallableDetails(@NotNull String pythonMethodName, boolean vectorized) {
            this.pythonMethodName = pythonMethodName;
            this.vectorized = vectorized;
        }
    }

    /**
     * A placeholder expression used to temporarily take the place of a node whose parent is being changed.
     * <p>
     * This used because the JavaParser sometimes incorrectly unsets a node's parent. For example, if {@code exprA} is
     * the parent of {@code exprB}, and a new node {@code exprX} is added as the parent of {@code exprB}, then
     * {@code exprX} will automatically become the parent of {@code exprB}, but setting {@code exprX} as the child of
     * {@code exprA} may cause {@code exprA} to descend into its (former) child {@code exprB} and set its parent to null
     * (instead of keeping {@code exprB}'s parent as {@code exprX}).
     */
    private static class DummyExpr extends Expression {
        protected DummyExpr() {
            super(TokenRange.INVALID);
        }

        @Override
        public <R, A> R accept(GenericVisitor<R, A> v, A arg) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <A> void accept(VoidVisitor<A> v, A arg) {
            throw new UnsupportedOperationException();
        }
    }
}
