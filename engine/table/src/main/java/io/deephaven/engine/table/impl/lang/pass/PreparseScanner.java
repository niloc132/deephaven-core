//
// Copyright (c) 2016-2026 Deephaven Data Labs and Patent Pending
//
package io.deephaven.engine.table.impl.lang.pass;

import io.deephaven.time.DateTimeUtils;
import io.deephaven.time.TimeLiteralReplacedExpression;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.Period;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Rewrites formula text into Java that JavaParser accepts, in one pass: a time literal ({@code 'PT1s'}) becomes a
 * generated variable, a backtick string becomes a double-quoted string, and a single {@code =} becomes {@code ==}.
 * String, char and backtick literals and comments are read whole, so nothing inside them is rewritten, and a quote
 * inside a comment does not open a string.
 */
public final class PreparseScanner {

    private PreparseScanner() {}

    /**
     * Preparses {@code formula}: the text JavaParser reads, and the time-literal variables it uses.
     *
     * @throws IllegalArgumentException if a single-quoted literal is neither a char nor a time literal
     */
    public static TimeLiteralReplacedExpression preparse(final String formula) {
        final StringBuilder converted = new StringBuilder(formula.length() + 16);
        final StringBuilder instanceVariables = new StringBuilder();
        final HashMap<String, Class<?>> newVariables = new HashMap<>();
        final Map<String, String> literals = new LinkedHashMap<>();
        final int[] indices = new int[TimeKind.values().length];

        final int len = formula.length();
        int pos = 0;
        while (pos < len) {
            final char c = formula.charAt(pos);
            if (c == '/' && pos + 1 < len && (formula.charAt(pos + 1) == '*' || formula.charAt(pos + 1) == '/')) {
                final int end = endOfComment(formula, pos);
                converted.append(formula, pos, end);
                pos = end;
            } else if (c == '`') {
                pos = backtickString(formula, pos, converted);
            } else if (c == '"') {
                final int end = endOfLiteral(formula, pos);
                final int stop = end < 0 ? len : end;
                converted.append(formula, pos, stop);
                pos = stop;
            } else if (c == '\'') {
                final int end = endOfLiteral(formula, pos);
                if (end < 0) {
                    converted.append(formula, pos, len);
                    break;
                }
                final String content = formula.substring(pos + 1, end - 1);
                if (content.length() <= 1 || content.charAt(0) == '\\') {
                    // a char, an escaped char, or a bad empty one, left for JavaParser
                    converted.append(formula, pos, end);
                } else {
                    final TimeKind kind = TimeKind.of(content);
                    final String name = kind.prefix + indices[kind.ordinal()]++;
                    converted.append(name);
                    instanceVariables.append(kind.declaration(name, content));
                    newVariables.put(name, kind.type);
                    literals.put(name, formula.substring(pos, end));
                }
                pos = end;
            } else {
                converted.append(c);
                if (c == '=') {
                    final char before = pos == 0 ? 0 : formula.charAt(pos - 1);
                    final char after = pos == len - 1 ? 0 : formula.charAt(pos + 1);
                    if (before != '=' && before != '<' && before != '>' && before != '!' && after != '=') {
                        converted.append('=');
                    }
                }
                pos++;
            }
        }
        return new TimeLiteralReplacedExpression(converted.toString(), instanceVariables.toString(), newVariables,
                literals);
    }

    // Appends the backtick string at start as a double-quoted one, escaping its double quotes, and returns the index
    // past it. An unterminated one runs to the end, without a closing quote.
    private static int backtickString(final String formula, final int start, final StringBuilder converted) {
        final int end = endOfLiteral(formula, start);
        final int contentEnd = end < 0 ? formula.length() : end - 1;
        converted.append('"');
        for (int i = start + 1; i < contentEnd; i++) {
            final char c = formula.charAt(i);
            if (c == '\\') {
                converted.append(c);
                if (i + 1 < contentEnd) {
                    converted.append(formula.charAt(++i));
                }
            } else {
                if (c == '"') {
                    converted.append('\\');
                }
                converted.append(c);
            }
        }
        if (end < 0) {
            return formula.length();
        }
        converted.append('"');
        return end;
    }

    /**
     * The index just past the {@code /*} or {@code //} comment that opens at {@code start}, or the formula's length if
     * it is unterminated. A line comment ends before its line terminator ({@code \n} or {@code \r}).
     */
    private static int endOfComment(final String formula, final int start) {
        if (formula.charAt(start + 1) == '*') {
            final int close = formula.indexOf("*/", start + 2);
            return close < 0 ? formula.length() : close + 2;
        }
        for (int i = start + 2; i < formula.length(); i++) {
            final char c = formula.charAt(i);
            if (c == '\n' || c == '\r') {
                return i;
            }
        }
        return formula.length();
    }

    /**
     * The index just past the backtick, double-quoted or single-quoted literal that opens at {@code start}, or -1 if it
     * is unterminated. A backslash escapes the next character.
     */
    private static int endOfLiteral(final String formula, final int start) {
        final char quote = formula.charAt(start);
        for (int i = start + 1; i < formula.length(); i++) {
            final char c = formula.charAt(i);
            if (c == '\\') {
                i++;
            } else if (c == quote) {
                return i + 1;
            }
        }
        return -1;
    }

    /** The kinds of time literal, in the order a literal is tried, with the names and declarations they generate. */
    private enum TimeKind {
        INSTANT("_instant", Instant.class, "Instant", "parseInstant"), PERIOD("_period", Period.class,
                "java.time.Period", "parsePeriod"), DURATION("_duration", Duration.class, "java.time.Duration",
                        "parseDuration"), LOCAL_DATE("_localDate", LocalDate.class, "java.time.LocalDate",
                                "parseLocalDate"), LOCAL_TIME("_localTime", LocalTime.class, "java.time.LocalTime",
                                        "parseLocalTime"), TIME_ZONE("_timeZone", ZoneId.class, "java.time.ZoneId",
                                                "parseTimeZone");

        private final String prefix;
        private final Class<?> type;
        private final String declaredType;
        private final String parseMethod;

        TimeKind(final String prefix, final Class<?> type, final String declaredType, final String parseMethod) {
            this.prefix = prefix;
            this.type = type;
            this.declaredType = declaredType;
            this.parseMethod = parseMethod;
        }

        private String declaration(final String name, final String content) {
            return "        private " + declaredType + " " + name + "=DateTimeUtils." + parseMethod + "(\"" + content
                    + "\");\n";
        }

        private static TimeKind of(final String content) {
            if (DateTimeUtils.parseInstantQuiet(content) != null) {
                return INSTANT;
            } else if (DateTimeUtils.parsePeriodQuiet(content) != null) {
                return PERIOD;
            } else if (DateTimeUtils.parseDurationQuiet(content) != null) {
                return DURATION;
            } else if (DateTimeUtils.parseLocalDateQuiet(content) != null) {
                return LOCAL_DATE;
            } else if (DateTimeUtils.parseLocalTimeQuiet(content) != null) {
                return LOCAL_TIME;
            } else if (DateTimeUtils.parseTimeZoneQuiet(content) != null) {
                return TIME_ZONE;
            }
            throw new IllegalArgumentException(
                    "Cannot parse literal as a datetime, date, time, duration, period, or timezone: " + content);
        }
    }
}
