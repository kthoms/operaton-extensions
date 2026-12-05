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
package io.github.kthoms.operaton.plugin.correlationinbox.example;

import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Places orders: starts an instance of the order process with the order id as its correlation key. */
@RestController
public class OrderService {

    /** The name of the message the process waits for; also the message the webhook submits. */
    static final String PAYMENT_MESSAGE = "payment-received";

    /** An order as the shop sends it. */
    public record Order(String orderId) {}

    private final RuntimeService runtimeService;

    public OrderService(RuntimeService runtimeService) {
        this.runtimeService = runtimeService;
    }

    @PostMapping("/orders")
    public ResponseEntity<Map<String, String>> place(@RequestBody Order order) {
        String processInstanceId = runtimeService
                .startProcessInstanceByKey("order-fulfilment", Map.of("orderId", order.orderId()))
                .getId();
        return ResponseEntity.accepted().body(Map.of("processInstanceId", processInstanceId));
    }
}
