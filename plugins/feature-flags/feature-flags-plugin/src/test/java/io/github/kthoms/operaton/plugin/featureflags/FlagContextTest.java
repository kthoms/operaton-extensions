/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.featureflags;

import static org.assertj.core.api.Assertions.assertThat;

import dev.openfeature.sdk.Value;
import dev.openfeature.sdk.providers.memory.Flag;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.variable.Variables;

/** Targeting: the evaluation context is built from the execution the expression runs in. */
class FlagContextTest {

    private final Engines engines = new Engines();

    @AfterEach
    void close() {
        engines.close();
    }

    private static Flag<Boolean> rule(java.util.function.Predicate<dev.openfeature.sdk.EvaluationContext> when) {
        return Flag.<Boolean>builder()
                .variant("on", true)
                .variant("off", false)
                .defaultVariant("off")
                .contextEvaluator((flag, ctx) -> when.test(ctx))
                .build();
    }

    private String route(ProcessEngine engine, String businessKey, Map<String, Object> variables) {
        String id = engine.getRuntimeService()
                .startProcessInstanceByKey("route", businessKey, Variables.fromMap(variables))
                .getId();
        return Engines.activeTask(engine, id);
    }

    @Test
    void theBusinessKeyIsTheTargetingKey() {
        ProcessEngine engine = engines.start(Engines.plugin(Engines.provider(
                Map.of("beta", rule(ctx -> "alice-1".equals(ctx.getTargetingKey()))))));
        Engines.deploy(engine, "route", Engines.gateway("route", "${flag('beta', false)}"));

        assertThat(route(engine, "alice-1", Map.of())).isEqualTo("yes");
        assertThat(route(engine, "bob-2", Map.of())).isEqualTo("no");
    }

    @Test
    void processAttributesAreInTheContext() {
        ProcessEngine engine = engines.start(Engines.plugin(Engines.provider(Map.of(
                "attrs",
                rule(ctx -> "route".equals(ctx.getValue("processDefinitionKey").asString())
                        && ctx.getValue("processInstanceId") != null
                        && ctx.getValue("processDefinitionId") != null
                        && "k1".equals(ctx.getValue("businessKey").asString()))))));
        Engines.deploy(engine, "route", Engines.gateway("route", "${flag('attrs', false)}"));

        assertThat(route(engine, "k1", Map.of())).isEqualTo("yes");
    }

    @Test
    void configuredVariablesAreInTheContextAndOthersAreNot() {
        ProcessEngine engine = engines.start(Engines.plugin(
                Engines.provider(Map.of("vip", rule(ctx -> {
                    Value country = ctx.getValue("country");
                    Value amount = ctx.getValue("amount");
                    return country != null
                            && "DE".equals(country.asString())
                            && amount != null
                            && amount.asInteger() == 500
                            && ctx.getValue("secret") == null;
                }))),
                "country",
                "amount",
                "missing"));
        Engines.deploy(engine, "route", Engines.gateway("route", "${flag('vip', false)}"));

        assertThat(route(engine, "k", Map.of("country", "DE", "amount", 500, "secret", "x")))
                .isEqualTo("yes");
        assertThat(route(engine, "k", Map.of("country", "FR", "amount", 500))).isEqualTo("no");
    }

    @Test
    void theTenantIsInTheContext() {
        ProcessEngine engine = engines.start(Engines.plugin(Engines.provider(Map.of(
                "tenant-flag",
                rule(ctx -> "acme".equals(ctx.getValue("tenantId").asString()))))));
        engine.getRepositoryService()
                .createDeployment()
                .tenantId("acme")
                .addModelInstance("route.bpmn", Engines.gateway("route", "${flag('tenant-flag', false)}"))
                .deploy();

        String id = engine.getRuntimeService()
                .createProcessInstanceByKey("route")
                .processDefinitionTenantId("acme")
                .execute()
                .getId();
        assertThat(Engines.activeTask(engine, id)).isEqualTo("yes");
    }
}
