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

import io.github.kthoms.operaton.connector.camel.internal.LongText;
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

    /** Default {@code stringVariableLimit}: 2000 characters, the width of the text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    private volatile ProcessEngine processEngine;
    private volatile int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;

    public OperatonBpmComponent() {}

    public OperatonBpmComponent(ProcessEngine processEngine) {
        this.processEngine = processEngine;
    }

    /**
     * @param stringVariableLimit see {@link #setStringVariableLimit(int)}
     * @throws IllegalArgumentException for a limit outside 1 to 4000
     */
    public OperatonBpmComponent(ProcessEngine processEngine, int stringVariableLimit) {
        this.processEngine = processEngine;
        setStringVariableLimit(stringVariableLimit);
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

    /** The longest text a producer or consumer of this component stores as a string variable. */
    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    /**
     * The longest text stored as a string variable, 1 to 4000; longer text becomes a JSON object value (needs Spin
     * JSON in the engine). Default 2000, the width of the engine's text column ACT_RU_VARIABLE.TEXT_ on Oracle; the
     * other supported databases hold 4000.
     *
     * @throws IllegalArgumentException for a limit outside 1 to 4000
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
    }
}
