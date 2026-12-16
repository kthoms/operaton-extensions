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
package io.github.kthoms.operaton.plugin.idempotentstart;

import static io.github.kthoms.operaton.plugin.idempotentstart.DuplicateStartMode.REJECT;
import static io.github.kthoms.operaton.plugin.idempotentstart.DuplicateStartMode.RETURN_EXISTING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.idempotentstart.Engines.OpenEngine;
import java.time.Duration;
import java.util.Date;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.runtime.ProcessInstanceWithVariables;

/**
 * The finished window: an instance that ended less than the window before a start still holds its business key.
 * The engine's clock is frozen and moved, so the boundaries are exact (history stores milliseconds).
 */
class FinishedWindowTest {

    private static final Duration WINDOW = Duration.ofHours(24);
    private static final long T0 = 1_800_000_000_000L;

    private OpenEngine open;
    private ProcessEngine engine;
    private RuntimeService runtime;

    @BeforeEach
    void startEngine() {
        ClockUtil.setCurrentTime(new Date(T0));
        open = Engines.open(Engines.plugin(
                new StartRule("order-intake", REJECT, WINDOW), new StartRule("order-quick", RETURN_EXISTING, WINDOW)));
        engine = open.engine();
        runtime = engine.getRuntimeService();
        Engines.deploy(engine, Models.waiting("order-intake"), Models.straightThrough("order-quick"));
    }

    @AfterEach
    void closeEngine() {
        ClockUtil.reset();
        open.close();
    }

    private void at(long millisAfterT0) {
        ClockUtil.setCurrentTime(new Date(T0 + millisAfterT0));
    }

    private String endAnInstanceAtT0() {
        ProcessInstance instance = runtime.startProcessInstanceByKey("order-intake", "4711");
        engine.getTaskService()
                .complete(engine.getTaskService()
                        .createTaskQuery()
                        .processInstanceId(instance.getId())
                        .singleResult()
                        .getId());
        return instance.getId();
    }

    @Test
    void anInstanceThatEndedWithinTheWindowRejectsTheStart() {
        String ended = endAnInstanceAtT0();

        // the exact boundary: ended exactly WINDOW before the start still counts
        for (long offset : new long[] {0, 1, WINDOW.toMillis() - 1, WINDOW.toMillis()}) {
            at(offset);
            assertThatThrownBy(() -> runtime.startProcessInstanceByKey("order-intake", "4711"))
                    .as("start %d ms after the end", offset)
                    .isExactlyInstanceOf(DuplicateProcessInstanceException.class)
                    .hasMessageEndingWith("the process instance " + ended + " ended within the configured window")
                    .satisfies(e -> {
                        DuplicateProcessInstanceException d = (DuplicateProcessInstanceException) e;
                        assertThat(d.getExistingProcessInstanceId()).isEqualTo(ended);
                        assertThat(d.isExistingEnded()).isTrue();
                    });
        }
        assertThat(Engines.guardRows(engine)).isZero();
    }

    @Test
    void afterTheWindowTheKeyIsFree() {
        endAnInstanceAtT0();

        at(WINDOW.toMillis() + 1);
        ProcessInstance next = runtime.startProcessInstanceByKey("order-intake", "4711");

        assertThat(next).isNotInstanceOf(ExistingProcessInstance.class);
        assertThat(Engines.guardRows(engine)).isEqualTo(1);
    }

    @Test
    void aRunningInstanceRejectsWhateverItsAge() {
        ProcessInstance running = runtime.startProcessInstanceByKey("order-intake", "4711");
        at(WINDOW.toMillis() * 10);

        assertThatThrownBy(() -> runtime.startProcessInstanceByKey("order-intake", "4711"))
                .isExactlyInstanceOf(DuplicateProcessInstanceException.class)
                .hasMessageContaining(running.getId() + " is still running");
    }

    @Test
    void returnExistingReturnsTheEndedInstanceWithItsHistoricVariables() {
        ProcessInstance first = runtime.startProcessInstanceByKey("order-quick", "4711", Map.of("amount", 10));
        assertThat(first.isEnded()).isTrue();

        at(WINDOW.toMillis());
        ProcessInstanceWithVariables second = runtime.createProcessInstanceByKey("order-quick")
                .businessKey("4711")
                .setVariable("amount", 20)
                .executeWithVariablesInReturn();

        assertThat(second).isInstanceOf(ExistingProcessInstance.class);
        assertThat(second.getId()).isEqualTo(first.getId());
        assertThat(second.isEnded()).isTrue();
        assertThat(second.getVariables()).containsExactly(Map.entry("amount", 10));
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceBusinessKey("4711")
                        .count())
                .isEqualTo(1);

        at(WINDOW.toMillis() + 1);
        ProcessInstance third = runtime.startProcessInstanceByKey("order-quick", "4711");
        assertThat(third).isNotInstanceOf(ExistingProcessInstance.class);
        assertThat(third.getId()).isNotEqualTo(first.getId());
    }
}
