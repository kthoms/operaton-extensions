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
package io.github.kthoms.operaton.plugin.mockitohelpers.mock;

import org.mockito.Mockito;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.ExecutionListener;

/** An ExecutionListener whose behavior is described with {@code onExecution...} methods. */
public class FluentExecutionListenerMock extends FluentMock<ExecutionListener, DelegateExecution>
        implements ExecutionListener {

    public FluentExecutionListenerMock() {
        super(Mockito.mock(ExecutionListener.class), DelegateExecution.class);
    }

    @Override
    public void notify(DelegateExecution execution) throws Exception {
        mock.notify(execution);
    }

    @Override
    protected void answer(Behavior<DelegateExecution> behavior) {
        try {
            Mockito.doAnswer(invocation -> {
                        behavior.apply(invocation.getArgument(0));
                        return null;
                    })
                    .when(mock)
                    .notify(any());
        } catch (Exception e) {
            throw new IllegalStateException("cannot stub the ExecutionListener mock", e);
        }
    }
}
