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

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** The configured rules in their order; the first rule whose pattern matches a key applies. Immutable. */
final class StartRules {

    private final List<StartRule> rules;

    StartRules(List<StartRule> rules) {
        Set<String> patterns = new HashSet<>();
        for (StartRule rule : rules) {
            if (rule == null) {
                throw new IllegalArgumentException("the rules contain a null entry");
            }
            if (!patterns.add(rule.pattern())) {
                throw new IllegalArgumentException("the definition key pattern '" + rule.pattern()
                        + "' is configured twice; keep one rule per pattern");
            }
        }
        this.rules = List.copyOf(rules);
    }

    /** The rule of the process definition key, if any. */
    Optional<StartRule> match(String processDefinitionKey) {
        return rules.stream().filter(rule -> rule.matches(processDefinitionKey)).findFirst();
    }

    List<StartRule> all() {
        return rules;
    }

    boolean isEmpty() {
        return rules.isEmpty();
    }
}
