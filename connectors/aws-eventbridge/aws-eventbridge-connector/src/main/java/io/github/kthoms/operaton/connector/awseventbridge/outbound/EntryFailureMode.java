/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.outbound;

/** What an immediate put-events call does when entries are still not accepted after the retries. */
public enum EntryFailureMode {
    /** The step fails (exception, incident after the job retries); accepted entries are put again by a retry. */
    FAIL,
    /** The step completes; the result variables name the failed entries and the process decides. */
    REPORT
}
