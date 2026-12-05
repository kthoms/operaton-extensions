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
package io.github.kthoms.operaton.connector.mqtt;

import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/** Fails with a long, multi-line message that quotes business data. */
public class LongMessageFailingDelegate implements JavaDelegate {

    /** The second line, which must not travel to the dead-letter topic. */
    public static final String SECRET = "SECRET-LINE-2-iban-DE89370400440532013000";

    @Override
    public void execute(DelegateExecution execution) {
        throw new IllegalStateException("first line of the failure\n" + SECRET + "\n" + "x".repeat(5000));
    }
}
