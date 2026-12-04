/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi.internal;

import graphql.schema.idl.RuntimeWiring;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.TypeDefinitionRegistry;
import io.github.kthoms.operaton.plugin.graphqlapi.GraphQlApiSettings;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Supplier;
import org.operaton.bpm.engine.ProcessEngine;

/** Assembles the schema and registers every data fetcher. */
public final class Wiring {

    /** The schema files on the classpath; a test asserts this list equals the files in {@code graphql/}. */
    public static final List<String> SCHEMA_RESOURCES = List.of(
            "graphql/scalars.graphqls",
            "graphql/repository.graphqls",
            "graphql/runtime.graphqls",
            "graphql/identity.graphqls",
            "graphql/history.graphqls",
            "graphql/schema.graphqls");

    private Wiring() {}

    public static TypeDefinitionRegistry typeRegistry() {
        SchemaParser parser = new SchemaParser();
        TypeDefinitionRegistry registry = new TypeDefinitionRegistry();
        for (String resource : SCHEMA_RESOURCES) {
            try (InputStream in = Wiring.class.getClassLoader().getResourceAsStream(resource)) {
                if (in == null) {
                    throw new IllegalStateException("schema file " + resource + " is missing from the classpath");
                }
                try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                    registry.merge(parser.parse(reader));
                }
            } catch (IOException e) {
                throw new IllegalStateException("cannot read schema file " + resource, e);
            }
        }
        return registry;
    }

    public static RuntimeWiring.Builder configure(
            RuntimeWiring.Builder builder, Supplier<ProcessEngine> engine, GraphQlApiSettings settings) {
        Fetchers f = new Fetchers(engine, settings);
        builder.scalar(Scalars.DATE_TIME).scalar(Scalars.LONG);

        builder.type("Query", t -> {
            f.field(t, "processDefinitions", f::processDefinitions);
            f.field(t, "processDefinition", f::processDefinition);
            f.field(t, "processInstances", f::processInstances);
            f.field(t, "processInstance", f::processInstance);
            f.field(t, "tasks", f::tasks);
            f.field(t, "task", f::task);
            f.field(t, "incidents", f::incidents);
            f.field(t, "historicProcessInstances", f::historicProcessInstances);
            f.field(t, "historicActivityInstances", f::historicActivityInstances);
            f.field(t, "historicTaskInstances", f::historicTaskInstances);
            f.field(t, "historicIncidents", f::historicIncidents);
            f.field(t, "historicVariables", f::historicVariables);
            f.field(t, "users", f::users);
            f.field(t, "user", f::user);
            f.field(t, "groups", f::groups);
            f.field(t, "group", f::group);
            return t;
        });
        builder.type("Mutation", t -> {
            f.field(t, "startProcessInstance", f::startProcessInstance);
            f.field(t, "startProcessInstanceByMessage", f::startProcessInstanceByMessage);
            f.field(t, "correlateMessage", f::correlateMessage);
            f.field(t, "claimTask", f::claimTask);
            f.field(t, "unclaimTask", f::unclaimTask);
            f.field(t, "setAssignee", f::setAssignee);
            f.field(t, "completeTask", f::completeTask);
            return t;
        });
        builder.type("ProcessInstance", t -> {
            f.field(t, "processDefinition", f::instanceProcessDefinition);
            f.field(t, "variables", f::instanceVariables);
            f.field(t, "tasks", f::instanceTasks);
            f.field(t, "incidents", f::instanceIncidents);
            return t;
        });
        builder.type("Task", t -> {
            f.field(t, "assigneeUser", f::taskAssignee);
            f.field(t, "processInstance", f::taskProcessInstance);
            f.field(t, "processDefinition", f::taskProcessDefinition);
            f.field(t, "variables", f::taskVariables);
            return t;
        });
        builder.type("MessageCorrelationResult", t -> {
            f.field(t, "processInstance", f::correlationProcessInstance);
            return t;
        });
        builder.type("User", t -> {
            f.field(t, "groups", f::userGroups);
            return t;
        });
        builder.type("Group", t -> {
            f.field(t, "members", f::groupMembers);
            return t;
        });
        builder.type("HistoricProcessInstance", t -> {
            f.field(t, "activityInstances", f::historicInstanceActivities);
            f.field(t, "incidents", f::historicInstanceIncidents);
            f.field(t, "variables", f::historicInstanceVariables);
            return t;
        });
        return builder;
    }
}
