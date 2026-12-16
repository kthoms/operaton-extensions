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
package io.github.kthoms.operaton.plugin.idempotentstart.example;

import io.github.kthoms.operaton.plugin.idempotentstart.DuplicateProcessInstanceException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The endpoint the shop posts orders to. It starts the order process with the order number as business key and
 * answers 201. A second post of the same order number, while the order is in review or up to 24 hours after it was
 * accepted, is refused by the plugin; the handler maps the refusal to 409 Conflict with the existing process
 * instance, so the shop knows the order is already there.
 */
@RestController
public class OrderController {

    static final String PROCESS = "order-intake";

    /** An order as the shop sends it. */
    public record Order(String orderNumber, String customer, double amount) {}

    private final RuntimeService runtimeService;

    public OrderController(RuntimeService runtimeService) {
        this.runtimeService = runtimeService;
    }

    @PostMapping("/orders")
    public ResponseEntity<Map<String, Object>> receive(@RequestBody Order order) {
        // without a business key the plugin does not guard the start: an order without its number is refused here
        if (order.orderNumber() == null || order.orderNumber().isBlank()) {
            throw new IllegalArgumentException("an order needs an order number");
        }
        if (order.customer() == null) {
            throw new IllegalArgumentException("the order " + order.orderNumber() + " needs a customer");
        }
        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                PROCESS, order.orderNumber(), Map.of("customer", order.customer(), "amount", order.amount()));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("orderNumber", order.orderNumber());
        body.put("processInstanceId", instance.getId());
        return ResponseEntity.status(HttpStatus.CREATED).body(body);
    }

    /** The plugin's refusal of a duplicate start is a conflict with the order that already exists. */
    @ExceptionHandler(DuplicateProcessInstanceException.class)
    public ResponseEntity<Map<String, Object>> duplicate(DuplicateProcessInstanceException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("orderNumber", e.getBusinessKey());
        // null when a concurrent post of the same order won the race a moment earlier
        body.put("existingProcessInstanceId", e.getExistingProcessInstanceId());
        body.put("existingEnded", e.isExistingEnded());
        body.put("message", e.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> invalid(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
    }
}
