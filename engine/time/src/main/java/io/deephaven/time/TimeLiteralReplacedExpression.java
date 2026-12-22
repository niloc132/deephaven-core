//
// Copyright (c) 2016-2026 Deephaven Data Labs and Patent Pending
//
package io.deephaven.time;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * TimeLiteralReplacedExpression is a query expression with time, period, and datetime literals replaced by instance
 * variables. This contains the converted formula, instance variable declarations, a map of types of the instance
 * variables, and the literal each one replaced.
 */
public class TimeLiteralReplacedExpression {
    private final String convertedFormula;
    private final String instanceVariablesString;
    private final HashMap<String, Class<?>> newVariables;
    private final Map<String, String> literals;

    /**
     * @param convertedFormula the formula after replacing time, period, and datetime literals with variables
     * @param instanceVariablesString declarations of the variables, for a generated class body
     * @param newVariables the variables' names and types
     * @param literals each variable's literal as the formula wrote it, quotes included, by name
     */
    public TimeLiteralReplacedExpression(
            final String convertedFormula,
            final String instanceVariablesString,
            final HashMap<String, Class<?>> newVariables,
            final Map<String, String> literals) {
        this.convertedFormula = convertedFormula;
        this.instanceVariablesString = instanceVariablesString;
        this.newVariables = newVariables;
        this.literals = Collections.unmodifiableMap(literals);
    }

    /**
     * Gets the formula after replacing time, period, and datetime literals with variables.
     *
     * @return formula after replacing time, period, and datetime literals with variables.
     */
    public String getConvertedFormula() {
        return convertedFormula;
    }

    /**
     * An expression that declares new instance variables.
     *
     * @return expression that declares new instance variables.
     */
    public String getInstanceVariablesString() {
        return instanceVariablesString;
    }

    /**
     * Gets a map of names and types of new instance variables.
     *
     * @return a map of names and types of new instance variables.
     */
    public HashMap<String, Class<?>> getNewVariables() {
        return newVariables;
    }

    /**
     * Gets each new variable's literal as the formula wrote it, quotes included, by name.
     *
     * @return each new variable's literal, by name.
     */
    public Map<String, String> getLiterals() {
        return literals;
    }
}
