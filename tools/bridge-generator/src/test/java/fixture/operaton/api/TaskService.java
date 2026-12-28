/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.operaton.api;

import java.util.List;
import java.util.Map;
import java.util.Set;

public interface TaskService {
    Task newTask();

    void saveTask(Task task);

    TaskQuery createTaskQuery();

    void complete(String taskId, Map<String, Object> variables);

    List<Task> findAll(List<String> ids);

    void saveAll(List<Task> tasks);

    Map<String, Task> byId();

    Set<String> tags();

    void fail(String message);

    <T extends Task> T typedTask(String id);

    <T extends Task> T typedTaskOf(String id, Class<T> type);

    int countTasks(String... ids);

    Task[] allTasks();
}
