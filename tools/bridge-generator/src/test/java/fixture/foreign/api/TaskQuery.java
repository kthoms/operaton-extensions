/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.foreign.api;

public interface TaskQuery extends Query<TaskQuery, Task> {
    TaskQuery taskId(String id);

    TaskQuery or();

    TaskQuery endOr();

    TaskQuery taskCamundaFormKey(String formKey);
}
