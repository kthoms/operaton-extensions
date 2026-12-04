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

/**
 * Sends process variables to a Camel endpoint from an expression of a service task, {@code ${camel.sendTo('direct:x')}}.
 * The bean named {@code camel} is created by the Spring Boot starter; on a plain engine register a
 * {@link CamelServiceImpl} under that name in the engine's expression beans. Failures: see {@link CamelSender}.
 * The methods read the current execution from the engine's execution context, so they work only inside a
 * delegation; {@link CamelSendDelegate} has no such restriction.
 */
public interface CamelService {

    /** Sends all process variables as a map to the endpoint (in-out) and returns the reply body. */
    Object sendTo(String endpointUri) throws Exception;

    /**
     * Sends the named variables as a map. {@code ""} sends none, {@code null} all; a name with a trailing
     * {@code ?} may be missing or null, any other missing or null variable is an {@link IllegalArgumentException}.
     */
    Object sendTo(String endpointUri, String processVariables) throws Exception;

    /**
     * As {@link #sendTo(String, String)} and sets the exchange property {@code CamelOperatonBpmCorrelationKey}, with which
     * a route can correlate a later reply message ({@code operaton-bpm:message?correlationKeyName=...}).
     */
    Object sendTo(String endpointUri, String processVariables, String correlationKey) throws Exception;
}
