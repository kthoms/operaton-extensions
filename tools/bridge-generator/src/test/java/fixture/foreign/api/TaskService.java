/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.foreign.api;

import java.util.List;
import java.util.Map;
import java.util.Set;

public interface TaskService {
    int PRIORITY_DEFAULT = 50;
    String NAME = "tasks \"quoted\"\n";
    long BIG = 9_000_000_000L;
    double RATIO = 0.25;
    float SMALL = 1.5f;
    boolean ENABLED = true;
    char MARK = 'x';
    byte LOW_BYTE = -3;
    short MID = 300;

    Task newTask();

    void saveTask(Task task);

    TaskQuery createTaskQuery();

    void complete(String taskId, Map<String, Object> variables);

    List<Task> findAll(List<String> ids);

    void saveAll(List<Task> tasks);

    Map<String, Task> byId();

    Set<String> tags();

    void fail(String message);

    String unknownOperation();

    /** Names a type outside the API: the closure declares it. */
    fixture.foreign.api.impl.TaskEntity entityOf(String id);

    <T extends Task> T typedTask(String id);

    <T extends Task> T typedTaskOf(String id, Class<T> type);

    int countTasks(String... ids);

    Task[] allTasks();

    static TaskService noop() {
        return null;
    }
}
