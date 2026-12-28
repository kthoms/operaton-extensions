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
pub struct HistoricJobLogDto {
    /// The id of the log entry.
    #[serde(rename = "id", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub id: Option<Option<String>>,
    /// The time when the log entry has been written.
    #[serde(rename = "timestamp", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub timestamp: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The time after which the log entry should be removed by the History Cleanup job. Default format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`. For further info see the [docs](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/)
    #[serde(rename = "removalTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub removal_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The id of the associated job.
    #[serde(rename = "jobId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub job_id: Option<Option<String>>,
    /// The date on which the associated job is supposed to be processed.
    #[serde(rename = "jobDueDate", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub job_due_date: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The number of retries the associated job has left.
    #[serde(rename = "jobRetries", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub job_retries: Option<Option<i32>>,
    /// The execution priority the job had when the log entry was created.
    #[serde(rename = "jobPriority", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub job_priority: Option<Option<i64>>,
    /// The message of the exception that occurred by executing the associated job.
    #[serde(rename = "jobExceptionMessage", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub job_exception_message: Option<Option<String>>,
    /// The id of the activity on which the last exception occurred by executing the associated job.
    #[serde(rename = "failedActivityId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub failed_activity_id: Option<Option<String>>,
    /// The id of the job definition on which the associated job was created.
    #[serde(rename = "jobDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub job_definition_id: Option<Option<String>>,
    /// The job definition type of the associated job. See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/the-job-executor/#job-creation) for more information about job definition types.
    #[serde(rename = "jobDefinitionType", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub job_definition_type: Option<Option<String>>,
    /// The job definition configuration type of the associated job.
    #[serde(rename = "jobDefinitionConfiguration", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub job_definition_configuration: Option<Option<String>>,
    /// The id of the activity on which the associated job was created.
    #[serde(rename = "activityId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_id: Option<Option<String>>,
    /// The execution id on which the associated job was created.
    #[serde(rename = "executionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub execution_id: Option<Option<String>>,
    /// The id of the process instance on which the associated job was created.
    #[serde(rename = "processInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id: Option<Option<String>>,
    /// The id of the process definition which the associated job belongs to.
    #[serde(rename = "processDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_id: Option<Option<String>>,
    /// The key of the process definition which the associated job belongs to.
    #[serde(rename = "processDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_key: Option<Option<String>>,
    /// The id of the deployment which the associated job belongs to.
    #[serde(rename = "deploymentId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub deployment_id: Option<Option<String>>,
    /// The process instance id of the root process instance that initiated the process which the associated job belongs to.
    #[serde(rename = "rootProcessInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub root_process_instance_id: Option<Option<String>>,
    /// The id of the tenant that this historic job log entry belongs to.
    #[serde(rename = "tenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id: Option<Option<String>>,
    ///  The name of the host of the Process Engine where the job of this historic job log entry was executed.
    #[serde(rename = "hostname", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub hostname: Option<Option<String>>,
    /// The ID of the batch associated with this job. `null` if no batch is associated with this job. The following jobs are associated with batches: * Seed Jobs * Monitor Jobs * Batch Execution Jobs
    #[serde(rename = "batchId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub batch_id: Option<Option<String>>,
    /// A flag indicating whether this log represents the creation of the associated job.
    #[serde(rename = "creationLog", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub creation_log: Option<Option<bool>>,
    /// A flag indicating whether this log represents the failed execution of the associated job.
    #[serde(rename = "failureLog", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub failure_log: Option<Option<bool>>,
    /// A flag indicating whether this log represents the successful execution of the associated job.
    #[serde(rename = "successLog", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub success_log: Option<Option<bool>>,
    /// A flag indicating whether this log represents the deletion of the associated job.
    #[serde(rename = "deletionLog", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub deletion_log: Option<Option<bool>>,
}

impl HistoricJobLogDto {
    pub fn new() -> HistoricJobLogDto {
        HistoricJobLogDto {
            id: None,
            timestamp: None,
            removal_time: None,
            job_id: None,
            job_due_date: None,
            job_retries: None,
            job_priority: None,
            job_exception_message: None,
            failed_activity_id: None,
            job_definition_id: None,
            job_definition_type: None,
            job_definition_configuration: None,
            activity_id: None,
            execution_id: None,
            process_instance_id: None,
            process_definition_id: None,
            process_definition_key: None,
            deployment_id: None,
            root_process_instance_id: None,
            tenant_id: None,
            hostname: None,
            batch_id: None,
            creation_log: None,
            failure_log: None,
            success_log: None,
            deletion_log: None,
        }
    }
}

