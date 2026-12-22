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

#[derive(Clone, Default, Debug, PartialEq, Serialize, Deserialize)]
pub struct JobDefinitionDto {
    /// The id of the job definition.
    #[serde(rename = "id", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub id: Option<Option<String>>,
    /// The id of the process definition this job definition is associated with.
    #[serde(rename = "processDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_id: Option<Option<String>>,
    /// The key of the process definition this job definition is associated with.
    #[serde(rename = "processDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_key: Option<Option<String>>,
    /// The id of the activity this job definition is associated with.
    #[serde(rename = "activityId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_id: Option<Option<String>>,
    /// The type of the job which is running for this job definition. See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/the-job-executor/#job-creation) for more information about job types.
    #[serde(rename = "jobType", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub job_type: Option<Option<String>>,
    /// The configuration of a job definition provides details about the jobs which will be created. For example: for timer jobs it is the timer configuration.
    #[serde(rename = "jobConfiguration", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub job_configuration: Option<Option<String>>,
    /// The execution priority defined for jobs that are created based on this definition. May be `null` when the priority has not been overridden on the job definition level.
    #[serde(rename = "overridingJobPriority", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub overriding_job_priority: Option<Option<i64>>,
    /// Indicates whether this job definition is suspended or not.
    #[serde(rename = "suspended", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub suspended: Option<Option<bool>>,
    /// The id of the tenant this job definition is associated with.
    #[serde(rename = "tenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id: Option<Option<String>>,
    /// The id of the deployment this job definition is related to. In a deployment-aware setup, this leads to all jobs of the same definition being executed on the same node.
    #[serde(rename = "deploymentId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub deployment_id: Option<Option<String>>,
}

impl JobDefinitionDto {
    pub fn new() -> JobDefinitionDto {
        JobDefinitionDto {
            id: None,
            process_definition_id: None,
            process_definition_key: None,
            activity_id: None,
            job_type: None,
            job_configuration: None,
            overriding_job_priority: None,
            suspended: None,
            tenant_id: None,
            deployment_id: None,
        }
    }
}

