/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.featureflags;

import static org.assertj.core.api.Assertions.assertThat;

import dev.openfeature.sdk.providers.memory.Flag;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.model.bpmn.Bpmn;

/** Round 3: flag() inside a job command, with a Long default and a Date context variable, and from several threads. */
class FlagJobAndConcurrencyTest {

    private final Engines engines = new Engines();

    @AfterEach
    void close() {
        engines.close();
    }

    private static <T> Flag<T> of(T value) {
        return Flag.<T>builder().variant("v", value).defaultVariant("v").build();
    }

    @Test
    void flagIsEvaluatedInsideAJobCommandWithLongDefaultAndDateVariable() {
        ProcessEngine engine = engines.start(Engines.plugin(
                Engines.provider(Map.of(
                        "n",
                        Flag.<Integer>builder()
                                .variant("v", 7)
                                .defaultVariant("v")
                                .contextEvaluator((f, ctx) -> ctx.getValue("due") != null
                                                && ctx.getValue("due").asInstant() != null
                                        ? 7
                                        : 0)
                                .build())),
                "due"));
        engine.getRepositoryService()
                .createDeployment()
                .addModelInstance(
                        "job.bpmn",
                        Bpmn.createExecutableProcess("job")
                                .operatonHistoryTimeToLive(1)
                                .startEvent()
                                .operatonAsyncBefore()
                                .serviceTask("set")
                                .operatonExpression("${execution.setVariable('out', flag('n', fallback))}")
                                .userTask("wait")
                                .endEvent()
                                .done())
                .deploy();
        String id = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "job",
                        Variables.createVariables().putValue("due", new Date()).putValue("fallback", 3L))
                .getId();

        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(id)
                .singleResult();
        engine.getManagementService().executeJob(job.getId());

        Object out = engine.getRuntimeService().getVariable(id, "out");
        assertThat(out).isInstanceOf(Long.class).isEqualTo(7L);
    }

    @Test
    void parallelEvaluationsOfTwoEnginesNeverSeeEachOthersProvider() throws Exception {
        ProcessEngine gold = engines.start(Engines.plugin(Engines.provider(Map.of("tier", of("gold")))));
        ProcessEngine silver = engines.start(Engines.plugin(Engines.provider(Map.of("tier", of("silver")))));
        for (ProcessEngine engine : List.of(gold, silver)) {
            Engines.deploy(engine, "route", Engines.gateway("route", "${flag('tier', 'x') == 'gold'}"));
        }
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                boolean useGold = i % 2 == 0;
                ProcessEngine engine = useGold ? gold : silver;
                Callable<Boolean> task = () -> {
                    String id = engine.getRuntimeService()
                            .startProcessInstanceByKey("route")
                            .getId();
                    return ("yes".equals(Engines.activeTask(engine, id))) == useGold;
                };
                results.add(pool.submit(task));
            }
            for (Future<Boolean> result : results) {
                assertThat(result.get(60, TimeUnit.SECONDS)).isTrue();
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
