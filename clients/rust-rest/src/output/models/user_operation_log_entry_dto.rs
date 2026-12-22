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
pub struct UserOperationLogEntryDto {
    /// The unique identifier of this log entry.
    #[serde(rename = "id", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub id: Option<Option<String>>,
    /// The user who performed this operation.
    #[serde(rename = "userId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub user_id: Option<Option<String>>,
    /// Timestamp of this operation.
    #[serde(rename = "timestamp", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub timestamp: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The unique identifier of this operation. A composite operation that changes multiple properties has a common `operationId`.
    #[serde(rename = "operationId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub operation_id: Option<Option<String>>,
    /// The type of this operation, e.g., `Assign`, `Claim` and so on.
    #[serde(rename = "operationType", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub operation_type: Option<Option<String>>,
    /// The type of the entity on which this operation was executed, e.g., `Task` or `Attachment`.
    #[serde(rename = "entityType", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub entity_type: Option<Option<String>>,
    /// The name of the category this operation was associated with, e.g., `TaskWorker` or `Admin`.
    #[serde(rename = "category", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub category: Option<Option<String>>,
    /// An arbitrary annotation set by a user for auditing reasons.
    #[serde(rename = "annotation", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub annotation: Option<Option<String>>,
    /// The property changed by this operation.
    #[serde(rename = "property", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub property: Option<Option<String>>,
    /// The original value of the changed property.
    #[serde(rename = "orgValue", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub org_value: Option<Option<String>>,
    /// The new value of the changed property.
    #[serde(rename = "newValue", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub new_value: Option<Option<String>>,
    /// If not `null`, the operation is restricted to entities in relation to this deployment.
    #[serde(rename = "deploymentId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub deployment_id: Option<Option<String>>,
    /// If not `null`, the operation is restricted to entities in relation to this process definition.
    #[serde(rename = "processDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_id: Option<Option<String>>,
    /// If not `null`, the operation is restricted to entities in relation to process definitions with this key.
    #[serde(rename = "processDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_key: Option<Option<String>>,
    /// If not `null`, the operation is restricted to entities in relation to this process instance.
    #[serde(rename = "processInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id: Option<Option<String>>,
    /// If not `null`, the operation is restricted to entities in relation to this execution.
    #[serde(rename = "executionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub execution_id: Option<Option<String>>,
    /// If not `null`, the operation is restricted to entities in relation to this case definition. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    #[serde(rename = "caseDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_definition_id: Option<Option<String>>,
    /// If not `null`, the operation is restricted to entities in relation to this case instance. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    #[serde(rename = "caseInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_instance_id: Option<Option<String>>,
    /// If not `null`, the operation is restricted to entities in relation to this case execution. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    #[serde(rename = "caseExecutionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_execution_id: Option<Option<String>>,
    /// If not `null`, the operation is restricted to entities in relation to this task.
    #[serde(rename = "taskId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_id: Option<Option<String>>,
    /// If not `null`, the operation is restricted to entities in relation to this external task.
    #[serde(rename = "externalTaskId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub external_task_id: Option<Option<String>>,
    /// If not `null`, the operation is restricted to entities in relation to this batch.
    #[serde(rename = "batchId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub batch_id: Option<Option<String>>,
    /// If not `null`, the operation is restricted to entities in relation to this job.
    #[serde(rename = "jobId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub job_id: Option<Option<String>>,
    /// If not `null`, the operation is restricted to entities in relation to this job definition.
    #[serde(rename = "jobDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub job_definition_id: Option<Option<String>>,
    /// The time after which the entry should be removed by the History Cleanup job. [Default format](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/) `yyyy-MM-dd'T'HH:mm:ss.SSSZ`.
    #[serde(rename = "removalTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub removal_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The process instance id of the root process instance that initiated the process containing this entry.
    #[serde(rename = "rootProcessInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub root_process_instance_id: Option<Option<String>>,
}

impl UserOperationLogEntryDto {
    pub fn new() -> UserOperationLogEntryDto {
        UserOperationLogEntryDto {
            id: None,
            user_id: None,
            timestamp: None,
            operation_id: None,
            operation_type: None,
            entity_type: None,
            category: None,
            annotation: None,
            property: None,
            org_value: None,
            new_value: None,
            deployment_id: None,
            process_definition_id: None,
            process_definition_key: None,
            process_instance_id: None,
            execution_id: None,
            case_definition_id: None,
            case_instance_id: None,
            case_execution_id: None,
            task_id: None,
            external_task_id: None,
            batch_id: None,
            job_id: None,
            job_definition_id: None,
            removal_time: None,
            root_process_instance_id: None,
        }
    }
}

