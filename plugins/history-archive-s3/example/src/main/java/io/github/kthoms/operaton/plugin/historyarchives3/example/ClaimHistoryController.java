/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3.example;

import io.github.kthoms.operaton.plugin.historyarchives3.ArchiveNotFoundException;
import io.github.kthoms.operaton.plugin.historyarchives3.HistoryArchive;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * The service desk's view of a settled claim: {@code GET /api/claims/{processInstanceId}/history} returns the
 * archived history document from S3. It works the same before and after the engine's history cleanup removed the
 * claim from the database, because it never asks the engine.
 *
 * <p>The endpoint is open: {@link HistoryArchive#readJson} checks no authorization, and the document holds every
 * variable of the claim. A real service desk authorizes the caller for the claim before it reads the archive (for
 * example with Spring Security and its own claim-to-user mapping); this demo leaves that out.
 */
@RestController
public class ClaimHistoryController {

    private final HistoryArchive archive;

    public ClaimHistoryController(HistoryArchive archive) {
        this.archive = archive;
    }

    @GetMapping(value = "/api/claims/{processInstanceId}/history", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<byte[]> history(@PathVariable String processInstanceId) {
        try {
            return ResponseEntity.ok(archive.readJson(processInstanceId));
        } catch (ArchiveNotFoundException e) {
            // a claim that is still running, or never existed, has no archive: that is a plain 404 for the caller
            return ResponseEntity.notFound().build();
        }
    }
}
