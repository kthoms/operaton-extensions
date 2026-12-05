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

/**
 * How failed external tasks are retried: {@code retries} is the number of retries after the first failure (0: the
 * first failure creates an incident), {@code retryTimeout} the pause between them in milliseconds, and
 * {@code retryTimeouts} the pauses of the first retries (the last value of {@code retryTimeout} applies afterwards).
 * Derived from {@code TaskProcessor} of camunda-bpm-camel.
 */
public record RetryPolicy(int retries, long retryTimeout, long[] retryTimeouts) {

    /** @param taskRetries the retries of the task as the engine stores them, {@code null} before the first failure */
    public int retriesLeft(Integer taskRetries, SetExternalTaskRetries annotation) {
        int current = taskRetries == null ? retries : taskRetries;
        boolean decrease = taskRetries != null;
        int left;
        if (annotation == null) {
            left = decrease ? current - 1 : current;
        } else {
            left = annotation.relative() ? current + annotation.retries() : annotation.retries();
        }
        // the engine refuses negative retries: the failure would not be recorded and the task would loop without an
        // incident
        return Math.max(0, left);
    }

    public int attemptsStarted(Integer taskRetries, SetExternalTaskRetries annotation) {
        return retries - retriesLeft(taskRetries, annotation);
    }

    public long timeout(Integer taskRetries, SetExternalTaskRetries annotation) {
        if (retries < 1) {
            return 0;
        }
        int attempt = attemptsStarted(taskRetries, annotation);
        if (attempt >= 0 && attempt < retryTimeouts.length) {
            return retryTimeouts[attempt];
        }
        return retryTimeout;
    }
}
