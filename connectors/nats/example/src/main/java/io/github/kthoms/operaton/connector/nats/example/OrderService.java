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
package io.github.kthoms.operaton.connector.nats.example;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.springframework.stereotype.Component;

/** Builds the messages the order process sends. Stateless, thread-safe. */
@Component("orderService")
public class OrderService {

    /** The request to the credit service; the connector writes the map as JSON. */
    public Map<String, Object> creditRequest(DelegateExecution execution) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("customer", execution.getVariable("customer"));
        request.put("total", execution.getVariable("total"));
        return request;
    }

    /** The status event published to the stream at the end of the process. */
    public Map<String, Object> status(DelegateExecution execution, String status) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("orderNumber", execution.getVariable("orderNumber"));
        event.put("status", status);
        event.put("total", execution.getVariable("total"));
        return event;
    }
}
