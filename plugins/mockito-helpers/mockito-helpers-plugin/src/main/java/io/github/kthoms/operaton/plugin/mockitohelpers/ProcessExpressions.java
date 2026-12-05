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
package io.github.kthoms.operaton.plugin.mockitohelpers;

import io.github.kthoms.operaton.plugin.mockitohelpers.process.CallActivityMock;

/** Mocks of the processes that call activities call. */
public final class ProcessExpressions {

    private ProcessExpressions() {}

    /**
     * Starts the description of a stub for the called process; deploy it with
     * {@link CallActivityMock#deploy(org.operaton.bpm.engine.ProcessEngineServices)}.
     *
     * @param processDefinitionKey the key of the called process
     * @param mockedModelConfigurer adjusts the attributes of the stub model
     * @return the mock, to be described with further calls
     */
    public static CallActivityMock registerCallActivityMock(
            String processDefinitionKey, CallActivityMock.MockedModelConfigurer mockedModelConfigurer) {
        return new CallActivityMock(processDefinitionKey, mockedModelConfigurer);
    }

    /**
     * Starts the description of a stub for the called process; deploy it with
     * {@link CallActivityMock#deploy(org.operaton.bpm.engine.ProcessEngineServices)}.
     *
     * @param processDefinitionKey the key of the called process
     * @return the mock, to be described with further calls
     */
    public static CallActivityMock registerCallActivityMock(String processDefinitionKey) {
        return new CallActivityMock(processDefinitionKey);
    }
}
