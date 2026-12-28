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
pub struct JobDto {
    /// The id of the job.
    #[serde(rename = "id", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub id: Option<Option<String>>,
    /// The id of the associated job definition.
    #[serde(rename = "jobDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub job_definition_id: Option<Option<String>>,
    /// The date on which this job is supposed to be processed.
    #[serde(rename = "dueDate", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub due_date: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The id of the process instance which execution created the job.
    #[serde(rename = "processInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id: Option<Option<String>>,
    /// The specific execution id on which the job was created.
    #[serde(rename = "executionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub execution_id: Option<Option<String>>,
    /// The id of the process definition which this job belongs to.
    #[serde(rename = "processDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_id: Option<Option<String>>,
    /// The key of the process definition which this job belongs to.
    #[serde(rename = "processDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_key: Option<Option<String>>,
    /// The number of retries this job has left.
    #[serde(rename = "retries", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub retries: Option<Option<i32>>,
    /// The message of the exception that occurred, the last time the job was executed. Is null when no exception occurred.
    #[serde(rename = "exceptionMessage", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub exception_message: Option<Option<String>>,
    /// The id of the activity on which the last exception occurred, the last time the job was executed. Is null when no exception occurred.
    #[serde(rename = "failedActivityId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub failed_activity_id: Option<Option<String>>,
    /// A flag indicating whether the job is suspended or not.
    #[serde(rename = "suspended", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub suspended: Option<Option<bool>>,
    /// The job's priority for execution.
    #[serde(rename = "priority", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub priority: Option<Option<i64>>,
    /// The id of the tenant which this job belongs to.
    #[serde(rename = "tenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id: Option<Option<String>>,
    /// The date on which this job has been created.
    #[serde(rename = "createTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub create_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The ID of the batch associated with this job. `null` if no batch is associated with this job. The following jobs are associated with batches: * Seed Jobs * Monitor Jobs * Batch Execution Jobs
    #[serde(rename = "batchId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub batch_id: Option<Option<String>>,
}

impl JobDto {
    pub fn new() -> JobDto {
        JobDto {
            id: None,
            job_definition_id: None,
            due_date: None,
            process_instance_id: None,
            execution_id: None,
            process_definition_id: None,
            process_definition_key: None,
            retries: None,
            exception_message: None,
            failed_activity_id: None,
            suspended: None,
            priority: None,
            tenant_id: None,
            create_time: None,
            batch_id: None,
        }
    }
}

