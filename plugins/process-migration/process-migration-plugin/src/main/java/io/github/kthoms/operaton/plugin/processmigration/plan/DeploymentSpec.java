/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-7-migration/blob/ff21fbc4591b60189ebd7649f940bef5f1f3414c/camunda-bpm-migration/src/main/java/org/camunda/bpm/extension/migration/plan/DeploymentSpec.java (Apache-2.0)
 * Changes: adapted to org.operaton, Lombok replaced by a builder, the id is applied, validation.
 */
package io.github.kthoms.operaton.plugin.processmigration.plan;

import java.time.ZonedDateTime;

/**
 * Selects the deployment a process definition belongs to. Every property that is set must match.
 *
 * @param id                 deployment id
 * @param name               deployment name
 * @param earliestDeployment deployed after this instant
 * @param latestDeployment   deployed before this instant
 * @param source             deployment source
 * @param tenantId           tenant id
 */
public record DeploymentSpec(
        String id,
        String name,
        ZonedDateTime earliestDeployment,
        ZonedDateTime latestDeployment,
        String source,
        String tenantId) {

    public DeploymentSpec {
        if (id == null
                && name == null
                && earliestDeployment == null
                && latestDeployment == null
                && source == null
                && tenantId == null) {
            throw new IllegalArgumentException("a DeploymentSpec needs at least one criterion");
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Builder for {@link DeploymentSpec}. */
    public static final class Builder {
        private String id;
        private String name;
        private ZonedDateTime earliestDeployment;
        private ZonedDateTime latestDeployment;
        private String source;
        private String tenantId;

        private Builder() {}

        public Builder id(String id) {
            this.id = id;
            return this;
        }

        public Builder name(String name) {
            this.name = name;
            return this;
        }

        public Builder earliestDeployment(ZonedDateTime earliestDeployment) {
            this.earliestDeployment = earliestDeployment;
            return this;
        }

        public Builder latestDeployment(ZonedDateTime latestDeployment) {
            this.latestDeployment = latestDeployment;
            return this;
        }

        public Builder source(String source) {
            this.source = source;
            return this;
        }

        public Builder tenantId(String tenantId) {
            this.tenantId = tenantId;
            return this;
        }

        public DeploymentSpec build() {
            return new DeploymentSpec(id, name, earliestDeployment, latestDeployment, source, tenantId);
        }
    }
}
