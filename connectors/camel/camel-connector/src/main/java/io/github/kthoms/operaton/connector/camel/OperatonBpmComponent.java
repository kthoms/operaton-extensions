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

import java.util.Map;
import org.apache.camel.Endpoint;
import org.apache.camel.support.DefaultComponent;
import org.operaton.bpm.engine.ProcessEngine;

/**
 * The {@code operaton-bpm:} Camel component. The process engine is set explicitly
 * ({@link #OperatonBpmComponent(ProcessEngine)}) or, when the component starts without one, taken from the Camel
 * registry (a Spring application context in Spring Boot): exactly one {@link ProcessEngine} must be found, otherwise
 * the start fails.
 */
public class OperatonBpmComponent extends DefaultComponent {

    private volatile ProcessEngine processEngine;

    public OperatonBpmComponent() {}

    public OperatonBpmComponent(ProcessEngine processEngine) {
        this.processEngine = processEngine;
    }

    @Override
    protected Endpoint createEndpoint(String uri, String remaining, Map<String, Object> parameters) throws Exception {
        OperatonBpmOperation operation = OperatonBpmOperation.byIdentifier(remaining);
        OperatonBpmEndpoint endpoint = new OperatonBpmEndpoint(uri, this, operation);
        setProperties(endpoint, parameters);
        return endpoint;
    }

    @Override
    protected void doStart() throws Exception {
        super.doStart();
        if (processEngine == null) {
            processEngine = getCamelContext().getRegistry().findSingleByType(ProcessEngine.class);
        }
        if (processEngine == null) {
            throw new IllegalStateException("The operaton-bpm component has no process engine: set processEngine on the"
                    + " component or register exactly one ProcessEngine in the Camel registry");
        }
    }

    /** @throws IllegalStateException when the component has no process engine (not started, or none configured) */
    public ProcessEngine getProcessEngine() {
        ProcessEngine engine = processEngine;
        if (engine == null) {
            throw new IllegalStateException("The operaton-bpm component has no process engine (not started yet?)");
        }
        return engine;
    }

    public void setProcessEngine(ProcessEngine processEngine) {
        this.processEngine = processEngine;
    }
}
