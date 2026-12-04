/*
 * Modifications Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Ported from https://github.com/camunda-community-hub/camunda-dmn-xlsx (Apache-2.0)
 */

package io.github.kthoms.operaton.plugin.dmnxlsx.converter;

import java.util.regex.Pattern;

/**
 * Turns a cell value into the text of a DMN input or output entry.
 *
 * <p>Input entries (FEEL unary tests): a blank cell or {@code -} matches anything; numbers and
 * booleans are literals; a text starting with {@code >} or {@code <}, a range such as {@code [1..5]},
 * {@code (1..5]} or {@code [date and time("...")..date and time("...")]} and a text starting with
 * {@code =} (the FEEL expression after it) are passed on as FEEL; any other text is a string literal.
 *
 * <p>Output entries (FEEL expressions): a blank cell leaves the output unset; numbers and booleans
 * are literals; a text starting with {@code =} is the FEEL expression after it; any other text is a
 * string literal. Date cells become {@code date and time("...")} in both.
 */
final class FeelEntries {

    private static final Pattern RANGE = Pattern.compile("[\\[\\](].*\\.\\..*[\\[\\])]", Pattern.DOTALL);

    private FeelEntries() {}

    static String input(Grid.Value value) {
        if (value == null) {
            return "-";
        }
        if (value.kind() == Grid.Kind.TEXT) {
            String text = value.text();
            if (text.equals("-")) {
                return "-";
            }
            if (text.startsWith(">")
                    || text.startsWith("<")
                    || RANGE.matcher(text).matches()) {
                return text;
            }
        }
        return literalOrExpression(value);
    }

    static String output(Grid.Value value) {
        return value == null ? "" : literalOrExpression(value);
    }

    private static String literalOrExpression(Grid.Value value) {
        return switch (value.kind()) {
            case NUMBER, BOOLEAN -> value.text();
            case DATE_TIME -> "date and time(\"" + value.text() + "\")";
            case TEXT -> {
                if (value.text().startsWith("=")) {
                    String expression = value.text().substring(1).strip();
                    if (expression.isEmpty()) {
                        throw new XlsxConversionException(
                                "cell " + value.coordinate() + " holds '=' without a FEEL expression");
                    }
                    yield expression;
                }
                yield "\"" + value.text().replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
            }
        };
    }
}
