/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import java.io.IOException;
import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.cibseven.bpm.engine.delegate.JavaDelegate;

/** Throws a checked {@code IOException("disk gone")}, recorded so a test can check it arrives unchanged. */
public class CheckedDelegate implements JavaDelegate {

    @Override
    public void execute(DelegateExecution execution) throws IOException {
        IOException failure = new IOException("disk gone");
        Recorder.recordObject(failure);
        throw failure;
    }
}
