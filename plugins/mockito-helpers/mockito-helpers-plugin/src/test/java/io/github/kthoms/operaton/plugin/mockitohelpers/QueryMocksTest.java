/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.mockitohelpers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import io.github.kthoms.operaton.plugin.mockitohelpers.query.TaskQueryMock;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mockito;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.query.Query;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.runtime.ProcessInstanceQuery;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.task.TaskQuery;

/** Fluent query mocks: the services' create methods return a query whose results are stubbed. */
class QueryMocksTest {

    private static List<Method> factoryMethods() {
        return Arrays.stream(QueryMocks.class.getDeclaredMethods())
                .filter(m -> java.lang.reflect.Modifier.isPublic(m.getModifiers()))
                .filter(m -> m.getName().startsWith("mock") && m.getName().endsWith("Query"))
                .toList();
    }

    static Stream<Method> queryMockFactories() {
        return factoryMethods().stream();
    }

    @Test
    void aTaskQueryChainsFluentlyAndReturnsTheStubbedResults() {
        TaskService taskService = mock(TaskService.class);
        Task alice = mock(Task.class);
        Task bob = mock(Task.class);
        TaskQueryMock queryMock = QueryMocks.mockTaskQuery(taskService);
        queryMock.list(List.of(alice, bob));
        queryMock.singleResult(alice);
        queryMock.count(2);
        queryMock.listPage(List.of(bob), 1, 1);

        TaskQuery query = taskService
                .createTaskQuery()
                .processInstanceId("p1")
                .active()
                .taskAssignee("alice")
                .orderByTaskCreateTime()
                .asc();

        assertThat(query).isSameAs(queryMock.get());
        assertThat(query.list()).containsExactly(alice, bob);
        assertThat(query.singleResult()).isSameAs(alice);
        assertThat(query.count()).isEqualTo(2);
        assertThat(query.listPage(1, 1)).containsExactly(bob);
        assertThat(query.listPage(0, 10)).isEmpty();
    }

    @Test
    void anUnstubbedQueryReturnsEmptyResults() {
        TaskService taskService = mock(TaskService.class);
        QueryMocks.mockTaskQuery(taskService);

        TaskQuery query = taskService.createTaskQuery().active();

        assertThat(query.list()).isEmpty();
        assertThat(query.singleResult()).isNull();
        assertThat(query.count()).isZero();
    }

    @Test
    void aProcessInstanceQueryOfARuntimeServiceIsMocked() {
        RuntimeService runtimeService = mock(RuntimeService.class);
        ProcessInstance instance = mock(ProcessInstance.class);
        QueryMocks.mockProcessInstanceQuery(runtimeService).singleResult(instance);

        ProcessInstance found = runtimeService
                .createProcessInstanceQuery()
                .processDefinitionKey("loan-approval")
                .active()
                .singleResult();

        assertThat(found).isSameAs(instance);
    }

    @Test
    void severalQueriesOfOneServiceAreIndependent() {
        RuntimeService runtimeService = mock(RuntimeService.class);
        QueryMocks.mockProcessInstanceQuery(runtimeService).count(7);
        QueryMocks.mockExecutionQuery(runtimeService).count(3);

        ProcessInstanceQuery processInstances = runtimeService.createProcessInstanceQuery();

        assertThat(processInstances.count()).isEqualTo(7);
        assertThat(runtimeService.createExecutionQuery().count()).isEqualTo(3);
    }

    @Test
    void theServiceMustBeAMock() {
        TaskService real = (TaskService) java.lang.reflect.Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {TaskService.class}, (proxy, method, args) -> null);

        assertThatThrownBy(() -> QueryMocks.mockTaskQuery(real))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("the service must be a Mockito mock");
        assertThatThrownBy(() -> QueryMocks.mockTaskQuery(null)).isInstanceOf(IllegalArgumentException.class);
    }

    /** Class-level check: every factory binds its query to the create method of its service. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("queryMockFactories")
    void everyFactoryBindsTheQueryToTheCreateMethodOfItsService(Method factory) throws Exception {
        Class<?> serviceType = factory.getParameterTypes()[0];
        Object service = mock(serviceType);
        String createName = "create" + factory.getName().substring("mock".length());

        Object queryMock = factory.invoke(null, service);
        Object query = ((Supplier<?>) queryMock).get();
        Object created = serviceType.getMethod(createName).invoke(service);

        assertThat(created).isSameAs(query);
        assertThat(Mockito.mockingDetails(query).isMock()).isTrue();
        assertThat(query).isInstanceOf(Query.class);
        // a fluent method returns the same mock, the terminal operations return empty defaults
        assertThat(((Query<?, ?>) query).asc()).isSameAs(query);
        assertThat(((Query<?, ?>) query).list()).isEmpty();
        assertThat(((Query<?, ?>) query).count()).isZero();
    }

    /** A query mock class that has no factory in {@link QueryMocks} (or the reverse) is a bug. */
    @Test
    void everyQueryMockClassHasAFactoryAndTheReverse() throws IOException, URISyntaxException {
        Path classes = Path.of(TaskQueryMock.class
                        .getProtectionDomain()
                        .getCodeSource()
                        .getLocation()
                        .toURI())
                .resolve(TaskQueryMock.class.getPackageName().replace('.', '/'));
        List<String> mockClasses;
        try (Stream<Path> files = Files.list(classes)) {
            mockClasses = files.map(p -> p.getFileName().toString())
                    .filter(n -> n.endsWith("QueryMock.class") && !n.startsWith("Abstract"))
                    .map(n -> n.substring(0, n.length() - "QueryMock.class".length()))
                    .sorted()
                    .toList();
        }
        List<String> factories = factoryMethods().stream()
                .map(m -> m.getName().substring("mock".length(), m.getName().length() - "Query".length()))
                .sorted()
                .toList();

        assertThat(mockClasses).isNotEmpty().isEqualTo(factories);
    }
}
