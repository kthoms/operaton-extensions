/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.processmigration.example;

import io.github.kthoms.operaton.plugin.processmigration.MigrationReport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * The release night in one go: deploy version 1, take three orders, deploy version 2, look at the dry
 * run, migrate. Switched off with {@code example.auto-run=false}; {@code example.bad-order=true} adds an
 * order whose amount cannot be converted, so the dry run fails and nothing is migrated.
 */
@Component
public class ReleaseNight implements ApplicationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(ReleaseNight.class);

    private final OrderProcessReleases releases;
    private final OrderMigration migration;
    private final boolean autoRun;
    private final boolean badOrder;

    public ReleaseNight(
            OrderProcessReleases releases,
            OrderMigration migration,
            @Value("${example.auto-run:true}") boolean autoRun,
            @Value("${example.bad-order:false}") boolean badOrder) {
        this.releases = releases;
        this.migration = migration;
        this.autoRun = autoRun;
        this.badOrder = badOrder;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!autoRun) {
            return;
        }
        releases.deploy(1);
        releases.startOrder("alice", "12.50");
        releases.startOrder("bob", "99.00");
        releases.startOrder("carol", "250");
        if (badOrder) {
            releases.startOrder("erin", "twelve");
        }
        releases.deploy(2);

        MigrationReport dryRun = migration.dryRun();
        LOG.info("{}", dryRun.toText());
        if (dryRun.hasFailures()) {
            throw new IllegalStateException("the dry run found problems, not migrating:\n" + dryRun.toText());
        }
        LOG.info("{}", migration.migrate().toText());
    }
}
