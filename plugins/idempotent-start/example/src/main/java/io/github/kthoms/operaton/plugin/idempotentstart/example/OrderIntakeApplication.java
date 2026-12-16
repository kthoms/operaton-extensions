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

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * An order intake service: a shop posts each order to {@link OrderController}, which starts the order process with
 * the order number as business key. The shop retries a call that timed out; the idempotent start plugin (registered
 * by its starter, rules in {@code application.yaml}) makes sure a retry never creates a second order process.
 */
@SpringBootApplication
public class OrderIntakeApplication {

    public static void main(String[] args) {
        SpringApplication.run(OrderIntakeApplication.class, args);
    }
}
