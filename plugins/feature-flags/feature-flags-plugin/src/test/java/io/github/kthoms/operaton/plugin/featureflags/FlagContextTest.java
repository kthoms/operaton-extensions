/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.featureflags;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.openfeature.sdk.EvaluationContext;
import dev.openfeature.sdk.Value;
import dev.openfeature.sdk.providers.memory.Flag;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.AuthorizationException;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.authorization.Authorization;
import org.operaton.bpm.engine.authorization.Permissions;
import org.operaton.bpm.engine.authorization.Resources;
import org.operaton.bpm.engine.variable.Variables;

/** Targeting: the evaluation context is built from the execution the expression runs in. */
class FlagContextTest {

    private final Engines engines = new Engines();

    @AfterEach
    void close() {
        engines.close();
    }

    private static Flag<Boolean> rule(Predicate<EvaluationContext> when) {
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

    /**
     * With authorization on for custom code, an authenticated user without READ on the process definition still
     * evaluates flags: the definition key comes from the execution, not from a RepositoryService query.
     */
    @Test
    void theDefinitionKeyNeedsNoReadPermissionOnTheDefinition() {
        AtomicReference<EvaluationContext> seen = new AtomicReference<>();
        ProcessEngine engine = engines.start(
                Engines.plugin(Engines.provider(Map.of("attrs", rule(ctx -> {
                    seen.set(ctx);
                    return true;
                })))),
                configuration -> {
                    configuration.setAuthorizationEnabled(true);
                    configuration.setAuthorizationEnabledForCustomCode(true);
                });
        Engines.deploy(engine, "route", Engines.gateway("route", "${flag('attrs', false)}"));
        String definitionId = engine.getRepositoryService()
                .createProcessDefinitionQuery()
                .processDefinitionKey("route")
                .singleResult()
                .getId();
        grant(engine, "bob", Resources.PROCESS_DEFINITION, "route", Permissions.CREATE_INSTANCE);
        grant(engine, "bob", Resources.PROCESS_INSTANCE, "*", Permissions.CREATE);

        String id;
        engine.getIdentityService().setAuthenticatedUserId("bob");
        try {
            assertThatThrownBy(() -> engine.getRepositoryService().getProcessDefinition(definitionId))
                    .as("precondition: bob may not read the definition")
                    .isInstanceOf(AuthorizationException.class);
            id = engine.getRuntimeService().startProcessInstanceByKey("route").getId();
        } finally {
            engine.getIdentityService().clearAuthentication();
        }

        assertThat(Engines.activeTask(engine, id)).isEqualTo("yes");
        assertThat(seen.get().getValue("processDefinitionKey").asString()).isEqualTo("route");
        assertThat(seen.get().getValue("processDefinitionId").asString()).isEqualTo(definitionId);
    }

    private static void grant(
            ProcessEngine engine,
            String user,
            Resources resource,
            String resourceId,
            org.operaton.bpm.engine.authorization.Permission permission) {
        Authorization authorization =
                engine.getAuthorizationService().createNewAuthorization(Authorization.AUTH_TYPE_GRANT);
        authorization.setUserId(user);
        authorization.setResource(resource);
        authorization.setResourceId(resourceId);
        authorization.addPermission(permission);
        engine.getAuthorizationService().saveAuthorization(authorization);
    }

    /** One row of the context-variable table: the variable value and what the provider must receive. */
    private record Carried(String type, Object variable, Predicate<Value> received) {}

    /** Every variable type the README promises reaches the provider as the matching OpenFeature value. */
    @Test
    void everyPromisedVariableTypeReachesTheProvider() {
        Instant instant = Instant.parse("2026-12-23T10:15:30Z");
        List<Carried> table = List.of(
                new Carried("boolean", true, v -> v.isBoolean() && v.asBoolean()),
                new Carried("string", "DE", v -> v.isString() && "DE".equals(v.asString())),
                new Carried(
                        "integer", 42, v -> v.isNumber() && Integer.valueOf(42).equals(v.asObject())),
                new Carried(
                        "long",
                        5_000_000_000L,
                        v -> v.isNumber() && Long.valueOf(5_000_000_000L).equals(v.asObject())),
                new Carried("decimal (Double)", 0.25, v -> v.isNumber() && v.asDouble() == 0.25),
                new Carried("decimal (BigDecimal)", new BigDecimal("2.5"), v -> v.isNumber() && v.asDouble() == 2.5),
                new Carried("date", Date.from(instant), v -> v.isInstant() && instant.equals(v.asInstant())),
                new Carried(
                        "map",
                        Map.of("tier", "gold", "limit", 3),
                        v -> v.isStructure()
                                && "gold"
                                        .equals(v.asStructure().getValue("tier").asString())
                                && v.asStructure().getValue("limit").asInteger() == 3),
                new Carried(
                        "list",
                        List.of("a", 2),
                        v -> v.isList()
                                && v.asList().size() == 2
                                && "a".equals(v.asList().get(0).asString())
                                && v.asList().get(1).asInteger() == 2));
        AtomicReference<Value> received = new AtomicReference<>();
        ProcessEngine engine = engines.start(Engines.plugin(
                Engines.provider(Map.of("probe", rule(ctx -> {
                    received.set(ctx.getValue("v"));
                    return true;
                }))),
                "v"));
        Engines.deploy(engine, "route", Engines.gateway("route", "${flag('probe', false)}"));

        for (Carried row : table) {
            received.set(null);
            String id = engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "route",
                            Variables.createVariables()
                                    .putValueTyped("v", Variables.untypedValue(row.variable(), true)))
                    .getId();
            assertThat(Engines.activeTask(engine, id)).as(row.type()).isEqualTo("yes");
            assertThat(received.get()).as(row.type()).isNotNull().matches(row.received(), row.type());
        }
    }

    /** A map whose key is not text cannot become an OpenFeature structure: the command fails and names it. */
    @Test
    void aMapWithANonTextKeyFailsTheCommand() {
        ProcessEngine engine = engines.start(Engines.plugin(Engines.provider(Map.of("probe", rule(ctx -> true))), "v"));
        Engines.deploy(engine, "route", Engines.gateway("route", "${flag('probe', false)}"));

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "route",
                                Variables.createVariables()
                                        .putValueTyped("v", Variables.untypedValue(Map.of(1, "x"), true))))
                .isInstanceOf(ProcessEngineException.class)
                .hasStackTraceContaining("feature-flags: process variable 'v' is a map with a key that is not text: 1");
    }
}
