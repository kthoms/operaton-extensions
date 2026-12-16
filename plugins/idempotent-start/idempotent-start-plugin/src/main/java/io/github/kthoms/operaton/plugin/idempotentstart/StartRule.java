/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.plugin.idempotentstart;

import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Which process definitions are guarded, and how. Immutable and validated on creation.
 *
 * @param pattern a process definition key, or a pattern in which {@code *} stands for any (also no) characters,
 *     for example {@code order-*}; no blanks and none of the characters {@code = , ; @}
 * @param mode what a duplicate start does
 * @param finishedWindow also count instances that ended within this duration before the start, or {@code null}
 *     to count running instances only; positive and at most 36500 days
 */
public record StartRule(String pattern, DuplicateStartMode mode, Duration finishedWindow) {

    /** Upper bound of the window: 100 years keep all date arithmetic in range. */
    static final Duration MAX_WINDOW = Duration.ofDays(36_500);

    private static final Pattern VALID_PATTERN = Pattern.compile("[^\\s=,;@]+");

    public StartRule {
        if (pattern == null || !VALID_PATTERN.matcher(pattern).matches()) {
            throw new IllegalArgumentException("the definition key pattern '" + pattern
                    + "' is invalid: it must be non-empty, without blanks and without = , ; @");
        }
        if (mode == null) {
            throw new IllegalArgumentException(
                    "the rule for '" + pattern + "' needs a mode: reject or return-existing");
        }
        if (finishedWindow != null) {
            if (finishedWindow.isZero() || finishedWindow.isNegative()) {
                throw new IllegalArgumentException("the finished window of the rule for '" + pattern
                        + "' must be a positive duration, was " + finishedWindow);
            }
            if (finishedWindow.compareTo(MAX_WINDOW) > 0) {
                throw new IllegalArgumentException("the finished window of the rule for '" + pattern
                        + "' must not be longer than " + MAX_WINDOW + " (100 years), was " + finishedWindow);
            }
        }
    }

    /** A rule that counts running instances only. */
    public static StartRule of(String pattern, DuplicateStartMode mode) {
        return new StartRule(pattern, mode, null);
    }

    /** True when the process definition key matches the pattern (case-sensitive, as definition keys are). */
    public boolean matches(String processDefinitionKey) {
        return processDefinitionKey != null
                && regex().matcher(processDefinitionKey).matches();
    }

    private Pattern regex() {
        StringBuilder regex = new StringBuilder();
        for (String part : pattern.split("\\*", -1)) {
            if (!regex.isEmpty()) {
                regex.append(".*");
            }
            regex.append(Pattern.quote(part));
        }
        return Pattern.compile(regex.toString());
    }

    /**
     * Reads rules from text, the form {@code bpm-platform.xml} can carry: rules separated by {@code ,} or {@code ;},
     * each {@code pattern=mode} or {@code pattern=mode@window} with an ISO-8601 duration, for example {@code
     * order-intake=reject@PT24H, invoice-*=return-existing}. Blanks around the parts are ignored.
     *
     * @throws IllegalArgumentException when the text is empty or a rule cannot be read, naming the rule
     */
    public static List<StartRule> parseAll(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("the rules text is empty: expected pattern=mode[@window], ...");
        }
        List<StartRule> rules = new ArrayList<>();
        for (String entry : text.split("[,;]", -1)) {
            String rule = entry.strip();
            if (rule.isEmpty()) {
                throw new IllegalArgumentException("the rules text '" + text + "' has an empty rule");
            }
            rules.add(parse(rule));
        }
        return List.copyOf(rules);
    }

    private static StartRule parse(String rule) {
        int eq = rule.indexOf('=');
        if (eq < 0) {
            throw new IllegalArgumentException("the rule '" + rule + "' has no '=': expected pattern=mode[@window]");
        }
        String pattern = rule.substring(0, eq).strip();
        String rest = rule.substring(eq + 1);
        int at = rest.indexOf('@');
        String mode = at < 0 ? rest : rest.substring(0, at);
        Duration window = null;
        if (at >= 0) {
            String windowText = rest.substring(at + 1).strip();
            try {
                window = Duration.parse(windowText);
            } catch (DateTimeParseException e) {
                throw new IllegalArgumentException(
                        "the finished window '" + windowText + "' of the rule '" + rule
                                + "' is not an ISO-8601 duration such as PT24H or P7D",
                        e);
            }
        }
        return new StartRule(pattern, DuplicateStartMode.parse(mode), window);
    }
}
