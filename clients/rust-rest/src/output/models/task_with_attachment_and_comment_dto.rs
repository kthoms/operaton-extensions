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
pub struct TaskWithAttachmentAndCommentDto {
    /// Holds the appropriate variables for the task.
    #[serde(rename = "variables", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variables: Option<Option<std::collections::HashMap<String, models::VariableValueDto>>>,
    /// The task id.
    #[serde(rename = "id", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub id: Option<Option<String>>,
    /// The task name.
    #[serde(rename = "name", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub name: Option<Option<String>>,
    /// The assignee's id.
    #[serde(rename = "assignee", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub assignee: Option<Option<String>>,
    /// The owner's id.
    #[serde(rename = "owner", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub owner: Option<Option<String>>,
    /// The date the task was created on. [Default format](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/) `yyyy-MM-dd'T'HH:mm:ss.SSSZ`.
    #[serde(rename = "created", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub created: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The date the task was last updated. Every action that fires a [task update event](https://docs.operaton.org/docs/documentation/user-guide/process-engine/delegation-code/#task-listener-event-lifecycle) will update this property. [Default format](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/) `yyyy-MM-dd'T'HH:mm:ss.SSSZ`.
    #[serde(rename = "lastUpdated", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub last_updated: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The task's due date. [Default format](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/) `yyyy-MM-dd'T'HH:mm:ss.SSSZ`.
    #[serde(rename = "due", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub due: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The follow-up date for the task. [Default format](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/) `yyyy-MM-dd'T'HH:mm:ss.SSSZ`.
    #[serde(rename = "followUp", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub follow_up: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The task's delegation state. Possible values are `PENDING` and `RESOLVED`.
    #[serde(rename = "delegationState", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub delegation_state: Option<Option<DelegationState>>,
    /// The task's description.
    #[serde(rename = "description", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub description: Option<Option<String>>,
    /// The id of the execution the task belongs to.
    #[serde(rename = "executionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub execution_id: Option<Option<String>>,
    /// The id the parent task, if this task is a subtask.
    #[serde(rename = "parentTaskId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub parent_task_id: Option<Option<String>>,
    /// The task's priority.
    #[serde(rename = "priority", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub priority: Option<Option<i32>>,
    /// The id of the process definition the task belongs to.
    #[serde(rename = "processDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_id: Option<Option<String>>,
    /// The id of the process instance the task belongs to.
    #[serde(rename = "processInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id: Option<Option<String>>,
    /// The id of the case execution the task belongs to. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    #[serde(rename = "caseExecutionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_execution_id: Option<Option<String>>,
    /// The id of the case definition the task belongs to. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    #[serde(rename = "caseDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_definition_id: Option<Option<String>>,
    /// The id of the case instance the task belongs to. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    #[serde(rename = "caseInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_instance_id: Option<Option<String>>,
    /// The task's key.
    #[serde(rename = "taskDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_definition_key: Option<Option<String>>,
    /// Whether the task belongs to a process instance that is suspended.
    #[serde(rename = "suspended", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub suspended: Option<Option<bool>>,
    /// If not `null`, the form key for the task.
    #[serde(rename = "formKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub form_key: Option<Option<String>>,
    #[serde(rename = "operatonFormRef", skip_serializing_if = "Option::is_none")]
    pub operaton_form_ref: Option<Box<models::OperatonFormRef>>,
    /// If not `null`, the tenant id of the task.
    #[serde(rename = "tenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id: Option<Option<String>>,
    /// The task's state.
    #[serde(rename = "taskState", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_state: Option<Option<String>>,
    /// Specifies if an attachment exists for the task.
    #[serde(rename = "attachment", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub attachment: Option<Option<bool>>,
    /// Specifies if an comment exists for the task.
    #[serde(rename = "comment", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub comment: Option<Option<bool>>,
}

impl TaskWithAttachmentAndCommentDto {
    pub fn new() -> TaskWithAttachmentAndCommentDto {
        TaskWithAttachmentAndCommentDto {
            variables: None,
            id: None,
            name: None,
            assignee: None,
            owner: None,
            created: None,
            last_updated: None,
            due: None,
            follow_up: None,
            delegation_state: None,
            description: None,
            execution_id: None,
            parent_task_id: None,
            priority: None,
            process_definition_id: None,
            process_instance_id: None,
            case_execution_id: None,
            case_definition_id: None,
            case_instance_id: None,
            task_definition_key: None,
            suspended: None,
            form_key: None,
            operaton_form_ref: None,
            tenant_id: None,
            task_state: None,
            attachment: None,
            comment: None,
        }
    }
}
/// The task's delegation state. Possible values are `PENDING` and `RESOLVED`.
#[derive(Clone, Debug, Eq, PartialEq, Ord, PartialOrd, Hash, Serialize, Deserialize)]
pub enum DelegationState {
    #[serde(rename = "PENDING")]
    Pending,
    #[serde(rename = "RESOLVED")]
    Resolved,
    /// A value that this version of the client does not know, as the engine sent it.
    #[serde(untagged)]
    Unknown(String),
}

impl Default for DelegationState {
    fn default() -> DelegationState {
        Self::Pending
    }
}

