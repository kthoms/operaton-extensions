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

import java.util.Locale;

/** What a second start with the business key of an existing instance does. */
public enum DuplicateStartMode {

    /** The start fails with a {@link DuplicateProcessInstanceException}; nothing is created. */
    REJECT,

    /**
     * A start through {@code RuntimeService} (by key or id, also the instantiation builder with {@code
     * startBeforeActivity}) or {@code FormService.submitStartForm}, called outside any running engine command,
     * returns the existing instance as an {@link ExistingProcessInstance}. Every other start of a duplicate
     * (a call activity, a message start, a start from a delegate inside another command) fails as in {@link
     * #REJECT}, because the surrounding command cannot continue after the failed start.
     */
    RETURN_EXISTING;

    /**
     * Reads {@code reject} or {@code return-existing} (case-insensitive; {@code return_existing} is accepted too).
     *
     * @throws IllegalArgumentException for any other text, naming the accepted values
     */
    public static DuplicateStartMode parse(String text) {
        if (text == null) {
            throw new IllegalArgumentException("a duplicate start mode needs a value: reject or return-existing");
        }
        String normalized = text.strip().toUpperCase(Locale.ROOT).replace('-', '_');
        for (DuplicateStartMode mode : values()) {
            if (mode.name().equals(normalized)) {
                return mode;
            }
        }
        throw new IllegalArgumentException(
                "unknown duplicate start mode '" + text + "': expected reject or return-existing");
    }
}
