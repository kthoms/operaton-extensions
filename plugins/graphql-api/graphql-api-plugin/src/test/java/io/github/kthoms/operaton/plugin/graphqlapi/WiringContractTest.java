/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi;

import static org.assertj.core.api.Assertions.assertThat;

import graphql.language.FieldDefinition;
import graphql.language.ObjectTypeDefinition;
import graphql.schema.idl.RuntimeWiring;
import graphql.schema.idl.TypeDefinitionRegistry;
import io.github.kthoms.operaton.plugin.graphqlapi.internal.VariableConverter;
import io.github.kthoms.operaton.plugin.graphqlapi.internal.Views;
import io.github.kthoms.operaton.plugin.graphqlapi.internal.Wiring;
import java.io.IOException;
import java.lang.reflect.RecordComponent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Class-level guard of the schema: every schema file is loaded, every root field has a data fetcher, and
 * every field of every other type is backed by a record component or an explicit data fetcher. A field
 * added to a {@code .graphqls} file without its implementation fails here.
 */
class WiringContractTest {

    /** Object type of the schema -> the record that backs it. */
    static final Map<String, Class<?>> BACKING = Map.ofEntries(
            Map.entry("ProcessDefinition", Views.ProcessDefinitionView.class),
            Map.entry("ProcessInstance", Views.ProcessInstanceView.class),
            Map.entry("Task", Views.TaskView.class),
            Map.entry("Incident", Views.IncidentView.class),
            Map.entry("MessageCorrelationResult", Views.MessageCorrelationView.class),
            Map.entry("User", Views.UserView.class),
            Map.entry("Group", Views.GroupView.class),
            Map.entry("HistoricProcessInstance", Views.HistoricProcessInstanceView.class),
            Map.entry("HistoricActivityInstance", Views.HistoricActivityInstanceView.class),
            Map.entry("HistoricTaskInstance", Views.HistoricTaskInstanceView.class),
            Map.entry("HistoricIncident", Views.HistoricIncidentView.class),
            Map.entry("HistoricVariable", Views.HistoricVariableView.class),
            Map.entry("Variable", VariableConverter.VariableView.class));

    private final TypeDefinitionRegistry registry = Wiring.typeRegistry();
    private final RuntimeWiring wiring = Wiring.configure(
                    RuntimeWiring.newRuntimeWiring(),
                    () -> {
                        throw new IllegalStateException("not used");
                    },
                    GraphQlApiSettings.defaults())
            .build();

    @Test
    void everySchemaFileIsListed() throws IOException {
        try (Stream<Path> files = Files.list(Path.of("src/main/resources/graphql"))) {
            Set<String> onDisk =
                    files.map(f -> "graphql/" + f.getFileName()).collect(Collectors.toCollection(TreeSet::new));
            assertThat(onDisk).containsExactlyInAnyOrderElementsOf(Wiring.SCHEMA_RESOURCES);
        }
    }

    @Test
    void everyRootFieldHasADataFetcher() {
        for (String root : new String[] {"Query", "Mutation"}) {
            Set<String> declared = fields(root);
            assertThat(declared).as(root + " fields").isNotEmpty();
            assertThat(wiring.getDataFetchers().get(root).keySet())
                    .as(root)
                    .containsExactlyInAnyOrderElementsOf(declared);
        }
    }

    @Test
    void everyOtherObjectTypeIsBackedByARecord() {
        Set<String> objectTypes = registry.getTypes(ObjectTypeDefinition.class).stream()
                .map(ObjectTypeDefinition::getName)
                .filter(n -> !n.equals("Query") && !n.equals("Mutation"))
                .collect(Collectors.toCollection(TreeSet::new));

        assertThat(objectTypes).containsExactlyInAnyOrderElementsOf(BACKING.keySet());
    }

    @Test
    void everyFieldIsARecordComponentOrExplicitlyFetched() {
        for (Map.Entry<String, Class<?>> type : BACKING.entrySet()) {
            Set<String> components = Arrays.stream(type.getValue().getRecordComponents())
                    .map(RecordComponent::getName)
                    .collect(Collectors.toSet());
            Set<String> fetched = wiring.getDataFetchers()
                    .getOrDefault(type.getKey(), Map.of())
                    .keySet();
            for (String field : fields(type.getKey())) {
                assertThat(components.contains(field) || fetched.contains(field))
                        .as(type.getKey() + "." + field + " has neither a record component nor a data fetcher")
                        .isTrue();
            }
        }
    }

    private Set<String> fields(String type) {
        return registry.getTypeOrNull(type, ObjectTypeDefinition.class).getFieldDefinitions().stream()
                .map(FieldDefinition::getName)
                .collect(Collectors.toCollection(TreeSet::new));
    }
}
