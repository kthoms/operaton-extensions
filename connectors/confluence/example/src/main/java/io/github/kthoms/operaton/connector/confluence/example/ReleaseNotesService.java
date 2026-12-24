/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence.example;

import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.stereotype.Service;

/** Publishes the release notes of a release. */
@Service
public class ReleaseNotesService {

    public static final String PROCESS_KEY = "release-notes";

    private final RuntimeService runtimeService;

    public ReleaseNotesService(RuntimeService runtimeService) {
        this.runtimeService = runtimeService;
    }

    /**
     * Starts the release notes process. The version goes into a CQL query and a page title through the
     * connector's parameter binding, which keeps any text a literal, so it needs no validation here.
     *
     * @param releaseVersion the version, for example {@code 4.2.0}; business key and part of the page title
     * @param releaseNotes plain text; blank lines separate paragraphs
     * @param buildReport the bytes of the build report that is attached to the page
     * @return the process instance id
     */
    public String publish(String releaseVersion, String releaseNotes, byte[] buildReport) {
        return runtimeService
                .startProcessInstanceByKey(
                        PROCESS_KEY,
                        releaseVersion,
                        Map.of(
                                "releaseVersion", releaseVersion,
                                "releaseNotes", releaseNotes,
                                "buildReport", buildReport))
                .getId();
    }
}
