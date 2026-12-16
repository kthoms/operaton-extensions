/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.plugin.idempotentstart;

/**
 * What must be unique: definition key, business key and tenant.
 *
 * @param tenantId the tenant, or {@code null} for an instance without a tenant
 */
record GuardKey(String processDefinitionKey, String businessKey, String tenantId) {

    GuardKey {
        if (processDefinitionKey == null || businessKey == null || businessKey.isEmpty()) {
            throw new IllegalArgumentException("a guard key needs a definition key and a non-empty business key");
        }
    }

    @Override
    public String toString() {
        return "process definition '" + processDefinitionKey + "', business key '" + businessKey + "'"
                + (tenantId == null ? "" : ", tenant '" + tenantId + "'");
    }
}
