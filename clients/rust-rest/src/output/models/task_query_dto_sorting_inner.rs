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
pub struct TaskQueryDtoSortingInner {
    /// Sort the results lexicographically by a given criterion. Must be used in conjunction with the sortOrder parameter.
    #[serde(rename = "sortBy", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub sort_by: Option<Option<SortBy>>,
    /// Sort the results in a given order. Values may be `asc` for ascending order or `desc` for descending order. Must be used in conjunction with the sortBy parameter.
    #[serde(rename = "sortOrder", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub sort_order: Option<Option<SortOrder>>,
    #[serde(rename = "parameters", skip_serializing_if = "Option::is_none")]
    pub parameters: Option<Box<models::SortTaskQueryParametersDto>>,
}

impl TaskQueryDtoSortingInner {
    pub fn new() -> TaskQueryDtoSortingInner {
        TaskQueryDtoSortingInner {
            sort_by: None,
            sort_order: None,
            parameters: None,
        }
    }
}
/// Sort the results lexicographically by a given criterion. Must be used in conjunction with the sortOrder parameter.
#[derive(Clone, Debug, Eq, PartialEq, Ord, PartialOrd, Hash, Serialize, Deserialize)]
pub enum SortBy {
    #[serde(rename = "instanceId")]
    InstanceId,
    #[serde(rename = "caseInstanceId")]
    CaseInstanceId,
    #[serde(rename = "dueDate")]
    DueDate,
    #[serde(rename = "executionId")]
    ExecutionId,
    #[serde(rename = "caseExecutionId")]
    CaseExecutionId,
    #[serde(rename = "assignee")]
    Assignee,
    #[serde(rename = "created")]
    Created,
    #[serde(rename = "lastUpdated")]
    LastUpdated,
    #[serde(rename = "followUpDate")]
    FollowUpDate,
    #[serde(rename = "description")]
    Description,
    #[serde(rename = "id")]
    Id,
    #[serde(rename = "name")]
    Name,
    #[serde(rename = "nameCaseInsensitive")]
    NameCaseInsensitive,
    #[serde(rename = "priority")]
    Priority,
    #[serde(rename = "processVariable")]
    ProcessVariable,
    #[serde(rename = "executionVariable")]
    ExecutionVariable,
    #[serde(rename = "taskVariable")]
    TaskVariable,
    #[serde(rename = "caseExecutionVariable")]
    CaseExecutionVariable,
    #[serde(rename = "caseInstanceVariable")]
    CaseInstanceVariable,
    /// A value that this version of the client does not know, as the engine sent it.
    #[serde(untagged)]
    Unknown(String),
}

impl Default for SortBy {
    fn default() -> SortBy {
        Self::InstanceId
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

