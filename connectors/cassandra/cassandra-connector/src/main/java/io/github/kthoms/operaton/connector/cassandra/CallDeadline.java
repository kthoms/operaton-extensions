/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.cassandra;

import java.time.Duration;
import java.util.function.LongSupplier;

/**
 * The time limit of one call, shared by all its round trips: preparing each statement, executing it and fetching each
 * further page get what is left of it, never the whole limit again. Not thread-safe; one instance per call.
 */
final class CallDeadline {

    private final String operation;
    private final String connection;
    private final Duration limit;
    private final LongSupplier nanoClock;
    private final long deadline;

    /**
     * @param operation the connector id, for the message
     * @param connection the connection name, for the message
     * @param limit the time limit of the whole call
     * @param nanoClock monotonic time in nanoseconds ({@code System::nanoTime})
     */
    CallDeadline(String operation, String connection, Duration limit, LongSupplier nanoClock) {
        this.operation = operation;
        this.connection = connection;
        this.limit = limit;
        this.nanoClock = nanoClock;
        this.deadline = nanoClock.getAsLong() + limit.toNanos();
    }

    /**
     * What is left of the limit for {@code step}.
     *
     * @throws CassandraConnectorException when nothing is left: the step is not started
     */
    Duration remaining(String step) {
        long left = deadline - nanoClock.getAsLong();
        if (left <= 0) {
            throw new CassandraConnectorException(operation + " on connection '" + connection
                    + "' ran out of its time limit of " + describe(limit) + " before " + step);
        }
        return Duration.ofNanos(left);
    }

    /** {@code 30 s}, or {@code 1500 ms} for a limit that is no whole number of seconds. */
    static String describe(Duration limit) {
        return limit.toMillis() % 1000 == 0 ? limit.toSeconds() + " s" : limit.toMillis() + " ms";
    }
}
