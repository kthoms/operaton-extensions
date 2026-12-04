/*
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
 * Ported from https://github.com/camunda-community-hub/camunda-platform-7-camel (Apache-2.0)
 * and adapted to Operaton and Camel 4 by the Operaton Extensions contributors.
 */
package io.github.kthoms.operaton.connector.camel;

/** Names of the exchange headers and properties, and the URI scheme, of the {@code operaton-bpm} component. */
public final class OperatonBpmConstants {

    /** URI scheme of the component. */
    public static final String SCHEME = "operaton-bpm";

    public static final String EXCHANGE_HEADER_PROCESS_DEFINITION_KEY = "CamelOperatonBpmProcessDefinitionKey";
    public static final String EXCHANGE_HEADER_PROCESS_DEFINITION_ID = "CamelOperatonBpmProcessDefinitionId";
    public static final String EXCHANGE_HEADER_PROCESS_INSTANCE_ID = "CamelOperatonBpmProcessInstanceId";
    public static final String EXCHANGE_HEADER_PROCESS_PRIO = "CamelOperatonBpmProcessInstancePrio";
    public static final String EXCHANGE_HEADER_BUSINESS_KEY = "CamelOperatonBpmBusinessKey";
    public static final String EXCHANGE_HEADER_CORRELATION_KEY = "CamelOperatonBpmCorrelationKey";
    public static final String EXCHANGE_HEADER_CORRELATION_KEY_TYPE = "CamelOperatonBpmCorrelationKeyType";
    public static final String EXCHANGE_HEADER_TASK = "CamelOperatonBpmExternalTask";
    public static final String EXCHANGE_HEADER_RETRIESLEFT = "CamelOperatonBpmExternalRetriesLeft";
    public static final String EXCHANGE_HEADER_ATTEMPTSSTARTED = "CamelOperatonBpmExternalAttemptsStarted";
    public static final String EXCHANGE_HEADER_TASKID = "CamelOperatonBpmExternalTaskId";
    /** Set by a route that answers a {@code sendTo} call: raise the BPMN error with this code. */
    public static final String EXCHANGE_HEADER_ERROR_CODE = "CamelOperatonBpmErrorCode";
    /** Optional message of the BPMN error raised through {@link #EXCHANGE_HEADER_ERROR_CODE}. */
    public static final String EXCHANGE_HEADER_ERROR_MESSAGE = "CamelOperatonBpmErrorMessage";
    /** A route that answers an external task with this body leaves the task untouched. */
    public static final String EXCHANGE_RESPONSE_IGNORE = "OperatonBpmExternalTaskIgnore";

    /** Default name of the process variable that receives a non-map message body. */
    public static final String DEFAULT_BODY_VARIABLE = "camelBody";

    private OperatonBpmConstants() {}
}
