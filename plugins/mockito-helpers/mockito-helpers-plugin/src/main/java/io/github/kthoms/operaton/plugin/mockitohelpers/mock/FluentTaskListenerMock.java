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
import org.operaton.bpm.engine.delegate.DelegateTask;
import org.operaton.bpm.engine.delegate.TaskListener;

/** A TaskListener whose behavior is described with {@code onExecution...} methods. */
public class FluentTaskListenerMock extends FluentMock<TaskListener, DelegateTask> implements TaskListener {

    public FluentTaskListenerMock() {
        super(Mockito.mock(TaskListener.class), DelegateTask.class);
    }

    @Override
    public void notify(DelegateTask delegateTask) {
        mock.notify(delegateTask);
    }

    @Override
    public void onExecutionThrowException(Exception exception) {
        answer(task -> {
            if (exception instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            throw new RuntimeException(exception);
        });
    }

    @Override
    protected void answer(Behavior<DelegateTask> behavior) {
        Mockito.doAnswer(invocation -> {
                    behavior.apply(invocation.getArgument(0));
                    return null;
                })
                .when(mock)
                .notify(any());
    }
}
