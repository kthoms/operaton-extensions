/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-7-camel (Apache-2.0)
 * and adapted to Operaton and Camel 4 by the Operaton Extensions contributors.
 */
package io.github.kthoms.operaton.connector.camel.externaltask;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Annotate an exception class to set the retry counter of the external task it fails, instead of the default
 * (one less than before).
 * <ul>
 * <li>{@code @SetExternalTaskRetries(retries = 0)}: create an incident now</li>
 * <li>{@code @SetExternalTaskRetries(retries = 0, relative = true)}: leave the counter unchanged</li>
 * <li>{@code @SetExternalTaskRetries(retries = -1, relative = true)}: one retry less than the task has now (the
 * default does the same for a task that failed before; on the first failure it keeps the configured retries)</li>
 * </ul>
 * A result below zero is raised to zero (an incident): the engine refuses negative retries.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface SetExternalTaskRetries {

    int retries();

    boolean relative() default false;
}
