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
    @SuppressWarnings("unchecked")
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
        // Object slots convert by the runtime class: a foreign task inside a Map<String, Object> reaches Operaton
        // as the Operaton task, element by element (nested lists too)
        service.complete("1", Map.of("task", task, "tasks", List.of(task, "x")));
        assertThat(operaton.completedWith.get("task")).isSameAs(operaton.tasks.get("1"));
        assertThat((List<Object>) operaton.completedWith.get("tasks")).containsExactly(operaton.tasks.get("1"), "x");
        OperatonFakes.FakeExecution execution = new OperatonFakes.FakeExecution();
        fixture.foreign.api.DelegateExecution foreignExecution =
                Bridge.toForeign(execution, fixture.foreign.api.DelegateExecution.class);
        foreignExecution.setVariable("task", task);
        assertThat(execution.variables.get("task")).isSameAs(operaton.tasks.get("1"));
        assertThat(foreignExecution.getVariable("task")).isSameAs(task);
        foreignExecution.setVariable("n", 5);
        assertThat(foreignExecution.getVariable("n")).isEqualTo(5);
        // a Collection<Object> and Map keys convert too; Optional<Object> and Object[] are never passed unconverted
        assertThat(foreignExecution.getVariableValues()).containsExactly(task, 5);
        assertThat(foreignExecution.getVariableNames()).containsKey(task);
        assertThat(gen.result.read("../bridge-name-map.txt"))
                .contains("fixture.foreign.api.DelegateExecution#findVariable(java.lang.String) -> NOT-IMPLEMENTED"
                        + " (fixture.operaton.api.DelegateExecution#findVariable(java.lang.String): types cannot be"
                        + " converted)\n")
                .contains("fixture.foreign.api.DelegateExecution#getVariableArray() -> NOT-IMPLEMENTED"
                        + " (fixture.operaton.api.DelegateExecution#getVariableArray(): types cannot be converted)\n")
                .contains("fixture.foreign.api.DelegateExecution#getVariableValues()"
                        + " -> fixture.operaton.api.DelegateExecution#getVariableValues()\n");
        assertThatThrownBy(() -> foreignExecution.findVariable("n"))
                .hasMessage("not implemented in the fixture bridge: DelegateExecution#findVariable");
        assertThat(gen.result.read("fixture/foreign/api/bridge/DelegateExecutionFacade.java"))
                .contains("this.delegate.setVariable(name, Bridge.toOperaton(value, Object.class));")
                .contains("return Bridge.toForeign(bridgeResult, Object.class);");
        assertThat(service.countTasks("a", "b", "c")).isEqualTo(3);
        // an array of a bridged type converts element by element, into an array of the foreign type
        Task second = service.newTask();
        Task[] all = service.allTasks();
        assertThat(all).hasSize(2).isExactlyInstanceOf(Task[].class);
        assertThat(all[0]).isSameAs(task);
        assertThat(all[1]).isSameAs(second);

        // Adapter contract
        assertThat(((Adapter<?>) service).unwrap()).isSameAs(operaton);
        assertThat(service).isSameAs(Bridge.toForeign(operaton, TaskService.class));
        assertThat(service).hasSameHashCodeAs(operaton);
        assertThat(service.toString()).isEqualTo("TaskService[" + operaton + "]");
        Task again = Bridge.toForeign(operaton.tasks.get("1"), Task.class);
        assertThat(again).isEqualTo(task);
        assertThat(service).isNotEqualTo(task);
        assertThat(Bridge.toOperaton(service, fixture.operaton.api.TaskService.class))
                .isSameAs(operaton);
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
        assertThat(gen.result.file("fixture/foreign/api/bridge/LonelyFacade.java"))
                .doesNotExist();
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
    @SuppressWarnings("unchecked")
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
                .contains(
                        "fixture.foreign.api.TaskService#typedTaskOf(java.lang.String,java.lang.Class) -> NOT-IMPLEMENTED"
                                + " (fixture.operaton.api.TaskService#typedTaskOf(java.lang.String,java.lang.Class):"
                                + " types cannot be converted)\n");
        // a generic facade's own type variable (Query<T, U>: U) may hold Operaton objects at run time: converted by
        // the runtime class, never passed through unconverted
        String map = gen.result.read("../bridge-name-map.txt");
        assertThat(map)
                .contains("fixture.foreign.api.Query#list() -> fixture.operaton.api.Query#list()\n")
                .contains("fixture.foreign.api.Query#singleResult() -> fixture.operaton.api.Query#singleResult()\n");
        Object rawQuery =
                Bridge.toForeign(new OperatonFakes.FakeTaskQuery(operaton, null), fixture.foreign.api.Query.class);
        assertThat(rawQuery.getClass().getName()).isEqualTo("fixture.foreign.api.bridge.QueryFacade");
        fixture.foreign.api.Query<?, ?> generic = (fixture.foreign.api.Query<?, ?>) rawQuery;
        assertThat((List<Object>) generic.list()).containsExactly(list.get(0), list.get(1));
        assertThat(generic.singleResult()).isSameAs(list.get(0));
        // default and static members without a working body are listed, so the map names every NotImplemented
        assertThat(map)
                .contains("fixture.foreign.api.Task#foreignOnly() -> NOT-IMPLEMENTED (default method, no Operaton"
                        + " counterpart)\n")
                .contains("fixture.foreign.api.TaskService#noop() -> NOT-IMPLEMENTED (static method)\n")
                .contains("fixture.foreign.api.Task#kind() -> NOT-IMPLEMENTED (default method;"
                        + " fixture.operaton.api.Task#kind(): types cannot be converted)\n");
        // every foreign member is named at most once per facade root
        assertThat(map.lines().filter(l -> !l.startsWith("reverse ")).map(l -> l.substring(0, l.indexOf(" -> "))))
                .doesNotHaveDuplicates();
    }

    @Test
    void collectionArgumentsConverted() {
        Task one = service.newTask();
        Task two = service.newTask();
        service.saveAll(List.of(one, two));
        assertThat(operaton.received).containsExactly(List.of(operaton.tasks.get("1"), operaton.tasks.get("2")));
        assertThat(service.findAll(List.of("2", "1"))).containsExactly(two, one);
        Map<String, Task> byId = service.byId();
        assertThat(byId.get("1")).isSameAs(one);
        assertThat(service.tags()).containsExactly("a", "b");
        // a bridged element type converts each element to the type the signature names (an engine object may
        // implement several mapped interfaces)
        assertThat(gen.result.read("fixture/foreign/api/bridge/TaskServiceFacade.java"))
                .contains("Bridge.toForeign(bridgeResult, List.class, Task.class)")
                .contains("Bridge.toOperaton(tasks, List.class, fixture.operaton.api.Task.class)")
                .contains("Bridge.toForeign(bridgeResult, Map.class, Task.class)")
                .doesNotContain("Set.class"); // Set<String>: no bridged type, passed through unchanged
    }
}
