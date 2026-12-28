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
pub struct HistoricTaskInstanceQueryDtoSortingInner {
    /// Sort the results lexicographically by a given criterion. Must be used in conjunction with the sortOrder parameter.
    #[serde(rename = "sortBy", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub sort_by: Option<Option<SortBy>>,
    /// Sort the results in a given order. Values may be `asc` for ascending order or `desc` for descending order. Must be used in conjunction with the sortBy parameter.
    #[serde(rename = "sortOrder", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub sort_order: Option<Option<SortOrder>>,
}

impl HistoricTaskInstanceQueryDtoSortingInner {
    pub fn new() -> HistoricTaskInstanceQueryDtoSortingInner {
        HistoricTaskInstanceQueryDtoSortingInner {
            sort_by: None,
            sort_order: None,
        }
    }
}
/// Sort the results lexicographically by a given criterion. Must be used in conjunction with the sortOrder parameter.
#[derive(Clone, Debug, Eq, PartialEq, Ord, PartialOrd, Hash, Serialize, Deserialize)]
pub enum SortBy {
    #[serde(rename = "taskId")]
    TaskId,
    #[serde(rename = "activityInstanceId")]
    ActivityInstanceId,
    #[serde(rename = "processDefinitionId")]
    ProcessDefinitionId,
    #[serde(rename = "processInstanceId")]
    ProcessInstanceId,
    #[serde(rename = "executionId")]
    ExecutionId,
    #[serde(rename = "duration")]
    Duration,
    #[serde(rename = "endTime")]
    EndTime,
    #[serde(rename = "startTime")]
    StartTime,
    #[serde(rename = "taskName")]
    TaskName,
    #[serde(rename = "taskDescription")]
    TaskDescription,
    #[serde(rename = "assignee")]
    Assignee,
    #[serde(rename = "owner")]
    Owner,
    #[serde(rename = "dueDate")]
    DueDate,
    #[serde(rename = "followUpDate")]
    FollowUpDate,
    #[serde(rename = "deleteReason")]
    DeleteReason,
    #[serde(rename = "taskDefinitionKey")]
    TaskDefinitionKey,
    #[serde(rename = "priority")]
    Priority,
    #[serde(rename = "caseDefinitionId")]
    CaseDefinitionId,
    #[serde(rename = "caseInstanceId")]
    CaseInstanceId,
    #[serde(rename = "caseExecutionId")]
    CaseExecutionId,
    #[serde(rename = "tenantId")]
    TenantId,
    /// A value that this version of the client does not know, as the engine sent it.
    #[serde(untagged)]
    Unknown(String),
}

impl Default for SortBy {
    fn default() -> SortBy {
        Self::TaskId
    }
}
/// Sort the results in a given order. Values may be `asc` for ascending order or `desc` for descending order. Must be used in conjunction with the sortBy parameter.
#[derive(Clone, Debug, Eq, PartialEq, Ord, PartialOrd, Hash, Serialize, Deserialize)]
pub enum SortOrder {
    #[serde(rename = "asc")]
    Asc,
    #[serde(rename = "desc")]
    Desc,
    /// A value that this version of the client does not know, as the engine sent it.
    #[serde(untagged)]
    Unknown(String),
}

impl Default for SortOrder {
    fn default() -> SortOrder {
        Self::Asc
    }
}

