// Copyright 2026 the Operaton Extensions contributors
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//     http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

use crate::models;
use serde::{Deserialize, Serialize};

/// JobDefinitionQueryDto : A Job definition query which defines a list of Job definitions
#[derive(Clone, Default, Debug, PartialEq, Serialize, Deserialize)]
pub struct JobDefinitionQueryDto {
    /// Filter by job definition id.
    #[serde(rename = "jobDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub job_definition_id: Option<Option<String>>,
    /// Only include job definitions which belong to one of the passed activity ids.
    #[serde(rename = "activityIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_id_in: Option<Option<Vec<String>>>,
    /// Only include job definitions which exist for the given process definition id.
    #[serde(rename = "processDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_id: Option<Option<String>>,
    /// Only include job definitions which exist for the given process definition key.
    #[serde(rename = "processDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_key: Option<Option<String>>,
    /// Only include job definitions which exist for the given job type. See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/the-job-executor/#job-creation) for more information about job types.
    #[serde(rename = "jobType", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub job_type: Option<Option<String>>,
    /// Only include job definitions which exist for the given job configuration. For example: for timer jobs it is the timer configuration.
    #[serde(rename = "jobConfiguration", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub job_configuration: Option<Option<String>>,
    /// Only include active job definitions. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "active", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub active: Option<Option<bool>>,
    /// Only include suspended job definitions. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "suspended", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub suspended: Option<Option<bool>>,
    /// Only include job definitions that have an overriding job priority defined. The only effective value is `true`. If set to `false`, this filter is not applied.
    #[serde(rename = "withOverridingJobPriority", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub with_overriding_job_priority: Option<Option<bool>>,
    /// Only include job definitions which belong to one of the passed tenant ids.
    #[serde(rename = "tenantIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id_in: Option<Option<Vec<String>>>,
    /// Only include job definitions which belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "withoutTenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub without_tenant_id: Option<Option<bool>>,
    /// Include job definitions which belong to no tenant. Can be used in combination with `tenantIdIn`. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "includeJobDefinitionsWithoutTenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub include_job_definitions_without_tenant_id: Option<Option<bool>>,
    /// An array of criteria to sort the result by. Each element of the array is                        an object that specifies one ordering. The position in the array                        identifies the rank of an ordering, i.e., whether it is primary, secondary,                        etc. Sorting has no effect for `count` endpoints.
    #[serde(rename = "sorting", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub sorting: Option<Option<Vec<models::JobDefinitionQueryDtoSortingInner>>>,
}

impl JobDefinitionQueryDto {
    /// A Job definition query which defines a list of Job definitions
    pub fn new() -> JobDefinitionQueryDto {
        JobDefinitionQueryDto {
            job_definition_id: None,
            activity_id_in: None,
            process_definition_id: None,
            process_definition_key: None,
            job_type: None,
            job_configuration: None,
            active: None,
            suspended: None,
            with_overriding_job_priority: None,
            tenant_id_in: None,
            without_tenant_id: None,
            include_job_definitions_without_tenant_id: None,
            sorting: None,
        }
    }
}

