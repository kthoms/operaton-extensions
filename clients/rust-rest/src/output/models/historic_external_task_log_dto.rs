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
pub struct HistoricExternalTaskLogDto {
    /// The id of the log entry.
    #[serde(rename = "id", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub id: Option<Option<String>>,
    /// The id of the external task.
    #[serde(rename = "externalTaskId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub external_task_id: Option<Option<String>>,
    /// The time when the log entry has been written.
    #[serde(rename = "timestamp", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub timestamp: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The topic name of the associated external task.
    #[serde(rename = "topicName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub topic_name: Option<Option<String>>,
    /// The id of the worker that posessed the most recent lock.
    #[serde(rename = "workerId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub worker_id: Option<Option<String>>,
    /// The number of retries the associated external task has left.
    #[serde(rename = "retries", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub retries: Option<Option<i32>>,
    /// The execution priority the external task had when the log entry was created.
    #[serde(rename = "priority", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub priority: Option<Option<i64>>,
    /// The message of the error that occurred by executing the associated external task.
    #[serde(rename = "errorMessage", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub error_message: Option<Option<String>>,
    /// The id of the activity on which the associated external task was created.
    #[serde(rename = "activityId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_id: Option<Option<String>>,
    /// The id of the activity instance on which the associated external task was created.
    #[serde(rename = "activityInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_instance_id: Option<Option<String>>,
    /// The execution id on which the associated external task was created.
    #[serde(rename = "executionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub execution_id: Option<Option<String>>,
    /// The id of the process instance on which the associated external task was created.
    #[serde(rename = "processInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id: Option<Option<String>>,
    /// The id of the process definition which the associated external task belongs to.
    #[serde(rename = "processDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_id: Option<Option<String>>,
    /// The key of the process definition which the associated external task belongs to.
    #[serde(rename = "processDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_key: Option<Option<String>>,
    /// The id of the tenant that this historic external task log entry belongs to.
    #[serde(rename = "tenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id: Option<Option<String>>,
    /// A flag indicating whether this log represents the creation of the associated external task.
    #[serde(rename = "creationLog", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub creation_log: Option<Option<bool>>,
    /// A flag indicating whether this log represents the failed execution of the associated external task.
    #[serde(rename = "failureLog", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub failure_log: Option<Option<bool>>,
    /// A flag indicating whether this log represents the successful execution of the associated external task.
    #[serde(rename = "successLog", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub success_log: Option<Option<bool>>,
    /// A flag indicating whether this log represents the deletion of the associated external task.
    #[serde(rename = "deletionLog", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub deletion_log: Option<Option<bool>>,
    /// The time after which this log should be removed by the History Cleanup job. Default format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`.  For further information, please see the [documentation](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/)
    #[serde(rename = "removalTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub removal_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The process instance id of the root process instance that initiated the process containing this log.
    #[serde(rename = "rootProcessInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub root_process_instance_id: Option<Option<String>>,
}

impl HistoricExternalTaskLogDto {
    pub fn new() -> HistoricExternalTaskLogDto {
        HistoricExternalTaskLogDto {
            id: None,
            external_task_id: None,
            timestamp: None,
            topic_name: None,
            worker_id: None,
            retries: None,
            priority: None,
            error_message: None,
            activity_id: None,
            activity_instance_id: None,
            execution_id: None,
            process_instance_id: None,
            process_definition_id: None,
            process_definition_key: None,
            tenant_id: None,
            creation_log: None,
            failure_log: None,
            success_log: None,
            deletion_log: None,
            removal_time: None,
            root_process_instance_id: None,
        }
    }
}

