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
pub struct HistoricTaskInstanceDto {
    /// The task id.
    #[serde(rename = "id", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub id: Option<Option<String>>,
    /// The key of the process definition the task belongs to.
    #[serde(rename = "processDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_key: Option<Option<String>>,
    /// The id of the process definition the task belongs to.
    #[serde(rename = "processDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_id: Option<Option<String>>,
    /// The id of the process instance the task belongs to.
    #[serde(rename = "processInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id: Option<Option<String>>,
    /// The id of the execution the task belongs to.
    #[serde(rename = "executionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub execution_id: Option<Option<String>>,
    /// The key of the case definition the task belongs to. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    #[serde(rename = "caseDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_definition_key: Option<Option<String>>,
    /// The id of the case definition the task belongs to. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    #[serde(rename = "caseDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_definition_id: Option<Option<String>>,
    /// The id of the case instance the task belongs to. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    #[serde(rename = "caseInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_instance_id: Option<Option<String>>,
    /// The id of the case execution the task belongs to. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    #[serde(rename = "caseExecutionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_execution_id: Option<Option<String>>,
    /// The id of the activity that this object is an instance of.
    #[serde(rename = "activityInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_instance_id: Option<Option<String>>,
    /// The task name.
    #[serde(rename = "name", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub name: Option<Option<String>>,
    /// The task's description.
    #[serde(rename = "description", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub description: Option<Option<String>>,
    /// The task's delete reason.
    #[serde(rename = "deleteReason", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub delete_reason: Option<Option<String>>,
    /// The owner's id.
    #[serde(rename = "owner", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub owner: Option<Option<String>>,
    /// The assignee's id.
    #[serde(rename = "assignee", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub assignee: Option<Option<String>>,
    /// The time the task was started. Default [format](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/) `yyyy-MM-dd'T'HH:mm:ss.SSSZ`.
    #[serde(rename = "startTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub start_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The time the task ended. Default [format](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/) `yyyy-MM-dd'T'HH:mm:ss.SSSZ`.
    #[serde(rename = "endTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub end_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The time the task took to finish (in milliseconds).
    #[serde(rename = "duration", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub duration: Option<Option<i64>>,
    /// The task's key.
    #[serde(rename = "taskDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_definition_key: Option<Option<String>>,
    /// The task's priority.
    #[serde(rename = "priority", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub priority: Option<Option<i32>>,
    /// The task's due date. Default [format](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/) `yyyy-MM-dd'T'HH:mm:ss.SSSZ`.
    #[serde(rename = "due", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub due: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The id of the parent task, if this task is a subtask.
    #[serde(rename = "parentTaskId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub parent_task_id: Option<Option<String>>,
    /// The follow-up date for the task. Default [format](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/) `yyyy-MM-dd'T'HH:mm:ss.SSSZ`.
    #[serde(rename = "followUp", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub follow_up: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The tenant id of the task instance.
    #[serde(rename = "tenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id: Option<Option<String>>,
    /// The time after which the task should be removed by the History Cleanup job. Default [format](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/) `yyyy-MM-dd'T'HH:mm:ss.SSSZ`.
    #[serde(rename = "removalTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub removal_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The process instance id of the root process instance that initiated the process containing this task.
    #[serde(rename = "rootProcessInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub root_process_instance_id: Option<Option<String>>,
    /// The task's state.
    #[serde(rename = "taskState", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_state: Option<Option<String>>,
}

impl HistoricTaskInstanceDto {
    pub fn new() -> HistoricTaskInstanceDto {
        HistoricTaskInstanceDto {
            id: None,
            process_definition_key: None,
            process_definition_id: None,
            process_instance_id: None,
            execution_id: None,
            case_definition_key: None,
            case_definition_id: None,
            case_instance_id: None,
            case_execution_id: None,
            activity_instance_id: None,
            name: None,
            description: None,
            delete_reason: None,
            owner: None,
            assignee: None,
            start_time: None,
            end_time: None,
            duration: None,
            task_definition_key: None,
            priority: None,
            due: None,
            parent_task_id: None,
            follow_up: None,
            tenant_id: None,
            removal_time: None,
            root_process_instance_id: None,
            task_state: None,
        }
    }
}

