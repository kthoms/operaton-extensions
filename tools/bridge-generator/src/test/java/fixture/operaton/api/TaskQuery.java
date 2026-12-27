/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.operaton.api;

public interface TaskQuery extends Query<TaskQuery, Task> {
    TaskQuery taskId(String id);

    TaskQuery or();

    TaskQuery endOr();

    TaskQuery taskOperatonFormKey(String formKey);
}
