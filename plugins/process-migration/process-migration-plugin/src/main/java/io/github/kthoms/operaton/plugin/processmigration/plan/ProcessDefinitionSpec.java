/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-7-migration/blob/ff21fbc4591b60189ebd7649f940bef5f1f3414c/camunda-bpm-migration/src/main/java/org/camunda/bpm/extension/migration/plan/ProcessDefinitionSpec.java (Apache-2.0)
 * Changes: adapted to org.operaton, Lombok replaced by a builder, a key is required, new: latest, tenantId and shortcut factories.
 */
package io.github.kthoms.operaton.plugin.processmigration.plan;

/**
 * Selects exactly one process definition. The migrator fails when the spec matches none or more than one.
 *
 * @param processDefinitionKey     the key (required)
 * @param versionTag               the version tag
 * @param processDefinitionVersion the version number
 * @param latest                   the latest version of the key (not with a version number or tag)
 * @param tenantId                 the tenant id
 * @param deploymentSpec           narrows by deployment
 */
public record ProcessDefinitionSpec(
        String processDefinitionKey,
        String versionTag,
        Integer processDefinitionVersion,
        boolean latest,
        String tenantId,
        DeploymentSpec deploymentSpec) {

    public ProcessDefinitionSpec {
        if (processDefinitionKey == null || processDefinitionKey.isBlank()) {
            throw new IllegalArgumentException("a ProcessDefinitionSpec needs a processDefinitionKey");
        }
        if (latest && (versionTag != null || processDefinitionVersion != null)) {
            throw new IllegalArgumentException("latest cannot be combined with a version or a version tag");
        }
    }

    /** The version {@code version} of {@code key}. */
    public static ProcessDefinitionSpec ofVersion(String key, int version) {
        return builder()
                .processDefinitionKey(key)
                .processDefinitionVersion(version)
                .build();
    }

    /** The definition of {@code key} carrying the version tag. */
    public static ProcessDefinitionSpec ofVersionTag(String key, String versionTag) {
        return builder().processDefinitionKey(key).versionTag(versionTag).build();
    }

    /** The latest version of {@code key}. */
    public static ProcessDefinitionSpec latest(String key) {
        return builder().processDefinitionKey(key).latest(true).build();
    }

    public static Builder builder() {
        return new Builder();
    }

    @Override
    public String toString() {
        return "ProcessDefinitionSpec[key=" + processDefinitionKey
                + (versionTag != null ? ", versionTag=" + versionTag : "")
                + (processDefinitionVersion != null ? ", version=" + processDefinitionVersion : "")
                + (latest ? ", latest" : "")
                + (tenantId != null ? ", tenant=" + tenantId : "")
                + (deploymentSpec != null ? ", " + deploymentSpec : "")
                + "]";
    }

    /** Builder for {@link ProcessDefinitionSpec}. */
    public static final class Builder {
        private String processDefinitionKey;
        private String versionTag;
        private Integer processDefinitionVersion;
        private boolean latest;
        private String tenantId;
        private DeploymentSpec deploymentSpec;

        private Builder() {}

        public Builder processDefinitionKey(String processDefinitionKey) {
            this.processDefinitionKey = processDefinitionKey;
            return this;
        }

        public Builder versionTag(String versionTag) {
            this.versionTag = versionTag;
            return this;
        }

        public Builder processDefinitionVersion(Integer processDefinitionVersion) {
            this.processDefinitionVersion = processDefinitionVersion;
            return this;
        }

        public Builder latest(boolean latest) {
            this.latest = latest;
            return this;
        }

        public Builder tenantId(String tenantId) {
            this.tenantId = tenantId;
            return this;
        }

        public Builder deploymentSpec(DeploymentSpec deploymentSpec) {
            this.deploymentSpec = deploymentSpec;
            return this;
        }

        public ProcessDefinitionSpec build() {
            return new ProcessDefinitionSpec(
                    processDefinitionKey, versionTag, processDefinitionVersion, latest, tenantId, deploymentSpec);
        }
    }
}
