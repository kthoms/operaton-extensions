/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.tools.bridgegen;

import fixture.operaton.api.NotFoundException;
import fixture.operaton.api.Task;
import fixture.operaton.api.TaskQuery;
import fixture.operaton.api.TaskService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** In-memory Operaton-side implementations the facades delegate to. */
final class OperatonFakes {

    private OperatonFakes() {}

    record FakeTask(String id) implements Task {
        @Override
        public String getId() {
            return id;
        }

        @Override
        public String getOperatonFormKey() {
            return "form-" + id;
        }
    }

    static final class FakeTaskService implements TaskService {
        final Map<String, Task> tasks = new LinkedHashMap<>();
        final List<Object> received = new ArrayList<>();
        Map<String, Object> completedWith;
        int counter;

        @Override
        public Task newTask() {
            FakeTask task = new FakeTask(String.valueOf(++counter));
            tasks.put(task.id(), task);
            return task;
        }

        @Override
        public void saveTask(Task task) {
            received.add(task);
        }

        @Override
        public TaskQuery createTaskQuery() {
            return new FakeTaskQuery(this, null);
        }

        @Override
        public void complete(String taskId, Map<String, Object> variables) {
            completedWith = variables;
        }

        @Override
        public List<Task> findAll(List<String> ids) {
            List<Task> out = new ArrayList<>();
            for (String id : ids) {
                out.add(tasks.get(id));
            }
            return out;
        }

        @Override
        public void saveAll(List<Task> list) {
            received.add(list);
        }

        @Override
        public Map<String, Task> byId() {
            return tasks;
        }

        @Override
        public Set<String> tags() {
            return new LinkedHashSet<>(List.of("a", "b"));
        }

        @Override
        public void fail(String message) {
            if (message.startsWith("plain")) {
                throw new IllegalStateException(message);
            }
            throw new NotFoundException(message);
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T extends Task> T typedTask(String id) {
            return (T) tasks.get(id);
        }

        @Override
        public <T extends Task> T typedTaskOf(String id, Class<T> type) {
            return type.cast(tasks.get(id));
        }

        @Override
        public int countTasks(String... ids) {
            return ids.length;
        }

        @Override
        public Task[] allTasks() {
            return tasks.values().toArray(new Task[0]);
        }
    }

    static final class FakeTaskQuery implements TaskQuery {
        final FakeTaskService service;
        final FakeTaskQuery parent;
        final List<String> criteria = new ArrayList<>();

        FakeTaskQuery(FakeTaskService service, FakeTaskQuery parent) {
            this.service = service;
            this.parent = parent;
        }

        @Override
        public TaskQuery taskId(String id) {
            criteria.add("id=" + id);
            return this;
        }

        @Override
        public TaskQuery or() {
            return new FakeTaskQuery(service, this);
        }

        @Override
        public TaskQuery endOr() {
            return parent;
        }

        @Override
        public TaskQuery taskOperatonFormKey(String formKey) {
            criteria.add("formKey=" + formKey);
            return this;
        }

        @Override
        public TaskQuery asc() {
            criteria.add("asc");
            return this;
        }

        @Override
        public List<Task> list() {
            return new ArrayList<>(service.tasks.values());
        }

        @Override
        public long count() {
            return service.tasks.size();
        }

        @Override
        public Task singleResult() {
            return service.tasks.values().iterator().next();
        }
    }

    static final class FakeExecution implements fixture.operaton.api.DelegateExecution {
        final Map<String, Object> variables = new LinkedHashMap<>();

        @Override
        public String getId() {
            return "exec-1";
        }

        @Override
        public void setVariable(String name, Object value) {
            variables.put(name, value);
        }

        @Override
        public Object getVariable(String name) {
            return variables.get(name);
        }

        @Override
        public java.util.Collection<Object> getVariableValues() {
            return new java.util.ArrayList<>(variables.values());
        }

        @Override
        public java.util.Optional<Object> findVariable(String name) {
            return java.util.Optional.ofNullable(variables.get(name));
        }

        @Override
        public Object[] getVariableArray() {
            return variables.values().toArray();
        }

        @Override
        public Map<Object, String> getVariableNames() {
            Map<Object, String> out = new LinkedHashMap<>();
            variables.forEach((k, v) -> out.put(v, k));
            return out;
        }
    }
}
