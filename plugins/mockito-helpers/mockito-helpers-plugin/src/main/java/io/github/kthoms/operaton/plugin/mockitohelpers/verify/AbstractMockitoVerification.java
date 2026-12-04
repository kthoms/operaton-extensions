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
import org.mockito.Mockito;
import org.mockito.verification.VerificationMode;

/**
 * Base implementation of {@link MockitoVerification}.
 *
 * @param <M> the mocked type
 * @param <P> the argument type of the verified method
 */
abstract class AbstractMockitoVerification<M, P> implements MockitoVerification<P> {

    protected final M mock;
    protected final ArgumentCaptor<P> argumentCaptor;

    AbstractMockitoVerification(M mock, Class<P> parameterType) {
        this.mock = mock;
        this.argumentCaptor = ArgumentCaptor.forClass(parameterType);
    }

    @Override
    public final ArgumentCaptor<P> executed() {
        return executed(Mockito.times(1));
    }

    @Override
    public final ArgumentCaptor<P> executedNever() {
        return executed(Mockito.never());
    }

    @Override
    public final ArgumentCaptor<P> executed(VerificationMode verificationMode) {
        try {
            doVerify(verificationMode);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("verification of " + mock + " failed", e);
        }
        return argumentCaptor;
    }

    /**
     * Performs {@code verify(mock, verificationMode).method(argumentCaptor.capture())}.
     *
     * @param verificationMode the mode to verify with
     * @throws Exception if the verified method declares one
     */
    protected abstract void doVerify(VerificationMode verificationMode) throws Exception;
}
