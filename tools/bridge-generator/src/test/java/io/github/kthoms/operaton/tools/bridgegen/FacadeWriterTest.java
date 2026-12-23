/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.tools.bridgegen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import fixture.core.Adapter;
import fixture.core.Bridge;
import fixture.core.HandwrittenRegistrations;
import fixture.foreign.api.NotFoundException;
import fixture.foreign.api.Task;
import fixture.foreign.api.TaskQuery;
import fixture.foreign.api.TaskService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class FacadeWriterTest {

    private final TestSupport.Generated gen = TestSupport.api();
    private OperatonFakes.FakeTaskService operaton;
    private TaskService service;

    @BeforeEach
    void setUp() {
        gen.registerAll();
        operaton = new OperatonFakes.FakeTaskService();
        service = Bridge.toForeign(operaton, TaskService.class);
    }

    @Test
    void generatedFacadeCompilesAndDelegates() {
        assertThat(service.getClass().getName()).isEqualTo("fixture.foreign.api.bridge.TaskServiceFacade");
        assertThat(HandwrittenRegistrations.calls).isEqualTo(1);

        Task task = service.newTask();
        assertThat(task.getId()).isEqualTo("1");
        assertThat(task.getCamundaFormKey()).isEqualTo("form-1"); // label-renamed method
        service.saveTask(task);
        assertThat(operaton.received).containsExactly(operaton.tasks.get("1")); // unwrapped, not re-wrapped
        service.complete("1", Map.of("a", 1));
        assertThat(operaton.completedWith).isEqualTo(Map.of("a", 1));
        assertThat(service.countTasks("a", "b", "c")).isEqualTo(3);

        // Adapter contract
        assertThat(((Adapter<?>) service).unwrap()).isSameAs(operaton);
        assertThat(service).isSameAs(Bridge.toForeign(operaton, TaskService.class));
        assertThat(service).hasSameHashCodeAs(operaton);
        assertThat(service.toString()).isEqualTo("TaskService[" + operaton + "]");
        Task again = Bridge.toForeign(operaton.tasks.get("1"), Task.class);
        assertThat(again).isEqualTo(task);
        assertThat(service).isNotEqualTo(task);
        assertThat(Bridge.toOperaton(service, fixture.operaton.api.TaskService.class)).isSameAs(operaton);
    }

    @Test
    void unmatchedMethodThrowsNotImplemented() {
        assertThatThrownBy(() -> service.unknownOperation())
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessage("not implemented in the fixture bridge: TaskService#unknownOperation");
        assertThat(gen.result.read("../bridge-name-map.txt"))
                .contains("fixture.foreign.api.TaskService#unknownOperation() -> NOT-IMPLEMENTED\n")
                .contains("fixture.foreign.api.TaskQuery#taskCamundaFormKey(java.lang.String)"
                        + " -> fixture.operaton.api.TaskQuery#taskOperatonFormKey(java.lang.String)\n")
                .contains("fixture.foreign.api.Lonely -> NOT-IMPLEMENTED\n")
                .contains("fixture.foreign.api.CamundaFormField -> fixture.operaton.api.OperatonFormField\n");
        assertThat(gen.result.file("fixture/foreign/api/bridge/LonelyFacade.java")).doesNotExist();
        assertThatThrownBy(() -> Bridge.toForeign(new Object(), fixture.foreign.api.Lonely.class))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no bridge mapping");
    }

    @Test
    void fluentQueryReturnsThis() {
        TaskQuery query = service.createTaskQuery();
        assertThat(query.taskId("1")).isSameAs(query);
        assertThat(query.asc()).isSameAs(query);
        assertThat(query.taskCamundaFormKey("k")).isSameAs(query);
        OperatonFakes.FakeTaskQuery target = (OperatonFakes.FakeTaskQuery) ((Adapter<?>) query).unwrap();
        assertThat(target.criteria).containsExactly("id=1", "asc", "formKey=k");
        // a method returning another query object returns that object's facade, not this
        TaskQuery nested = query.or();
        assertThat(nested).isNotSameAs(query);
        assertThat(nested.endOr()).isSameAs(query);
    }

    @Test
    void runtimeExceptionTranslated() {
        assertThatThrownBy(() -> service.fail("boom"))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("boom")
                .cause()
                .isInstanceOf(fixture.operaton.api.NotFoundException.class);
        assertThatThrownBy(() -> service.fail("plain"))
                .isExactlyInstanceOf(IllegalStateException.class)
                .hasMessage("plain")
                .hasNoCause();
    }

    @Test
    void genericBoundedTypeParameterMapped() {
        service.newTask();
        service.newTask();
        Task typed = service.typedTask("2");
        assertThat(typed.getId()).isEqualTo("2");
        assertThat(((Adapter<?>) typed).unwrap()).isSameAs(operaton.tasks.get("2"));
        TaskQuery query = service.createTaskQuery();
        List<Task> list = query.list();
        assertThat(list).extracting(Task::getId).containsExactly("1", "2");
        assertThat(list.get(0)).isInstanceOf(Adapter.class);
        assertThat(query.singleResult().getId()).isEqualTo("1");
        assertThat(query.count()).isEqualTo(2L);
        // a Class<T> argument with a foreign bound cannot cross: NotImplemented, recorded in the name map
        assertThatThrownBy(() -> service.typedTaskOf("2", Task.class))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessage("not implemented in the fixture bridge: TaskService#typedTaskOf");
        assertThat(gen.result.read("../bridge-name-map.txt"))
                .contains("fixture.foreign.api.TaskService#typedTaskOf(java.lang.String,java.lang.Class) -> NOT-IMPLEMENTED"
                        + " (fixture.operaton.api.TaskService#typedTaskOf(java.lang.String,java.lang.Class):"
                        + " types cannot be converted)\n");
        // a generic facade's own type variable (Query<T, U>: U) may hold Operaton objects at run time: never passed
        // through unconverted; the most-derived facade (TaskQueryFacade, U = Task) converts it
        String map = gen.result.read("../bridge-name-map.txt");
        assertThat(map)
                .contains("fixture.foreign.api.Query#list() -> NOT-IMPLEMENTED"
                        + " (fixture.operaton.api.Query#list(): types cannot be converted)\n")
                .contains("fixture.foreign.api.Query#singleResult() -> NOT-IMPLEMENTED"
                        + " (fixture.operaton.api.Query#singleResult(): types cannot be converted)\n")
                .contains("fixture.foreign.api.TaskQuery#list() -> fixture.operaton.api.TaskQuery#list()\n");
        // default and static members without a working body are listed, so the map names every NotImplemented
        assertThat(map)
                .contains("fixture.foreign.api.Task#foreignOnly() -> NOT-IMPLEMENTED (default method, no Operaton"
                        + " counterpart)\n")
                .contains("fixture.foreign.api.TaskService#noop() -> NOT-IMPLEMENTED (static method)\n");
        // every foreign member is named at most once per facade root
        assertThat(map.lines().filter(l -> !l.startsWith("reverse ")).map(l -> l.substring(0, l.indexOf(" -> "))))
                .doesNotHaveDuplicates();
    }

    @Test
    void collectionArgumentsConverted() {
        Task one = service.newTask();
        Task two = service.newTask();
        service.saveAll(List.of(one, two));
        assertThat(operaton.received)
                .containsExactly(List.of(operaton.tasks.get("1"), operaton.tasks.get("2")));
        assertThat(service.findAll(List.of("2", "1"))).containsExactly(two, one);
        Map<String, Task> byId = service.byId();
        assertThat(byId.get("1")).isSameAs(one);
        assertThat(service.tags()).containsExactly("a", "b");
    }
}
