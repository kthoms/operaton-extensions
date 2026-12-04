/*
 * Ported from https://github.com/camunda-community-hub/camunda-platform-7-mockito (Apache-2.0)
 * Original authors: Jan Galinski, Holisticon AG, and the camunda-platform-7-mockito contributors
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
 */
package io.github.kthoms.operaton.plugin.mockitohelpers.verify;

import org.mockito.ArgumentCaptor;
import org.mockito.verification.VerificationMode;

/**
 * Verifies the invocations of a mocked delegate or listener and captures the argument.
 *
 * @param <P> the argument type of the verified method (DelegateExecution, DelegateTask)
 */
public interface MockitoVerification<P> {

    /**
     * Verifies exactly one invocation.
     *
     * @return the captor holding the argument
     */
    ArgumentCaptor<P> executed();

    /**
     * Verifies that there was no invocation.
     *
     * @return the captor (empty)
     */
    ArgumentCaptor<P> executedNever();

    /**
     * @param verificationMode any Mockito verification mode, for example {@code times(3)}
     * @return the captor holding the arguments
     */
    ArgumentCaptor<P> executed(VerificationMode verificationMode);
}
