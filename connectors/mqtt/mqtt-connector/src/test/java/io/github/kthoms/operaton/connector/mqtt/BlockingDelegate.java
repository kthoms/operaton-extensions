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
package io.github.kthoms.operaton.connector.mqtt;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/** A slow engine call: blocks until the test opens the gate. */
public class BlockingDelegate implements JavaDelegate {

    private static volatile CountDownLatch gate = new CountDownLatch(1);
    private static final AtomicInteger ENTERED = new AtomicInteger();

    /** Closes the gate again and forgets earlier calls. */
    public static void reset() {
        ENTERED.set(0);
        gate = new CountDownLatch(1);
    }

    public static void open() {
        gate.countDown();
    }

    /** How many calls have entered the delegate. */
    public static int entered() {
        return ENTERED.get();
    }

    @Override
    public void execute(DelegateExecution execution) throws Exception {
        ENTERED.incrementAndGet();
        if (!gate.await(60, TimeUnit.SECONDS)) {
            throw new IllegalStateException("the test never opened the gate");
        }
    }
}
