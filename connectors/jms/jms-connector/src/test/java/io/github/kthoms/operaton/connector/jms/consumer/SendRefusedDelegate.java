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
package io.github.kthoms.operaton.connector.jms.consumer;

import io.github.kthoms.operaton.connector.jms.broker.JmsBroker;
import io.github.kthoms.operaton.connector.jms.publisher.JmsDeliveryException;
import io.github.kthoms.operaton.connector.jms.publisher.OutboundMessage;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * Sends immediately to the address in the {@code fullQueue} variable, which the broker refuses, and records the
 * refusal instead of failing the engine call: the engine call succeeds, the broker send does not.
 */
public class SendRefusedDelegate implements JavaDelegate {

    static volatile JmsBroker broker;
    static final AtomicInteger CALLS = new AtomicInteger();
    static final List<JmsDeliveryException> REFUSALS = new CopyOnWriteArrayList<>();

    static void reset(JmsBroker target) {
        broker = target;
        CALLS.set(0);
        REFUSALS.clear();
    }

    @Override
    public void execute(DelegateExecution execution) {
        CALLS.incrementAndGet();
        String queue = (String) execution.getVariable("fullQueue");
        try {
            broker.publisher()
                    .sendNow(
                            OutboundMessage.builder(queue).text("x".repeat(512)).build());
        } catch (JmsDeliveryException e) {
            REFUSALS.add(e);
        }
    }
}
