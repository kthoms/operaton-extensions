/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git.example;

import org.springframework.stereotype.Component;

/** Renders the files of a release for the process: {@code ${releaseFiles.valuesYaml(imageTag)}}. */
@Component("releaseFiles")
public class ReleaseFiles {

    /** The content of {@code deploy/values.yaml}: BPMN expression text is trimmed, so the final line break comes from here. */
    public String valuesYaml(String imageTag) {
        return "image:\n  tag: " + imageTag + "\n";
    }
}
