/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace.example;

import java.nio.charset.StandardCharsets;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.variable.Variables;
import org.springframework.stereotype.Component;

/** Writes the welcome letter of the new employee and keeps it as the file variable {@code welcomeLetter}. */
@Component("welcomeLetterDelegate")
public class WelcomeLetterDelegate implements JavaDelegate {

    @Override
    public void execute(DelegateExecution execution) {
        String letter = "Dear " + execution.getVariable("employeeName") + ",\n\n"
                + "welcome to the " + execution.getVariable("department") + " team! Your first day is "
                + execution.getVariable("startDate") + ".\n\nSee you soon,\nHuman Resources\n";
        execution.setVariable(
                "welcomeLetter",
                Variables.fileValue("welcome-letter.txt")
                        .file(letter.getBytes(StandardCharsets.UTF_8))
                        .mimeType("text/plain")
                        .create());
    }
}
