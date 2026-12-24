/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git.internal;

import java.util.LinkedHashMap;
import java.util.Map;
import org.eclipse.jgit.transport.PushResult;
import org.eclipse.jgit.transport.RemoteRefUpdate;

/**
 * Reads the result variables of a push from the server's confirmation. It runs after the remote
 * accepted the update, so a failure here must not fail the job (a retry would find nothing to push
 * but the process would repeat later steps): the caller logs it and writes the result variables as null (unset variables would break an output mapping).
 * Not API; the interface exists so a test can make the confirmation unreadable.
 */
@FunctionalInterface
public interface PushConfirmation {

    /**
     * The result variables of a confirmed push.
     *
     * @param results what the transport reported
     * @param branch the pushed branch, or {@code null}
     * @param tag the pushed tag, or {@code null}
     * @param commitId the commit the branch or tag points to
     */
    Map<String, Object> read(Iterable<PushResult> results, String branch, String tag, String commitId);

    /** The default: the branch, the tag, the commit and whether the remote was already up to date. */
    PushConfirmation DEFAULT = (results, branch, tag, commitId) -> {
        boolean upToDate = true;
        int updates = 0;
        for (PushResult result : results) {
            for (RemoteRefUpdate update : result.getRemoteUpdates()) {
                updates++;
                upToDate &= update.getStatus() == RemoteRefUpdate.Status.UP_TO_DATE;
            }
        }
        if (updates == 0) {
            throw new IllegalStateException("the remote reported no ref update");
        }
        Map<String, Object> values = new LinkedHashMap<>();
        if (branch != null) {
            values.put("branch", branch);
        }
        if (tag != null) {
            values.put("tag", tag);
        }
        values.put("commitId", commitId);
        values.put("upToDate", upToDate);
        return values;
    };
}
