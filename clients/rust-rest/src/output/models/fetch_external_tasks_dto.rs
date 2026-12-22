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
pub struct FetchExternalTasksDto {
    /// **Mandatory.** The id of the worker on which behalf tasks are fetched. The returned tasks are locked for that worker and can only be completed when providing the same worker id.
    #[serde(rename = "workerId")]
    pub worker_id: String,
    /// **Mandatory.** The maximum number of tasks to return.
    #[serde(rename = "maxTasks", deserialize_with = "Option::deserialize")]
    pub max_tasks: Option<i32>,
    /// A `boolean` value, which indicates whether the task should be fetched based on its priority or arbitrarily.
    #[serde(rename = "usePriority", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub use_priority: Option<Option<bool>>,
    /// The [Long Polling](https://docs.operaton.org/docs/documentation/user-guide/process-engine/external-tasks/#long-polling-to-fetch-and-lock-external-tasks) timeout in milliseconds.  **Note:** The value cannot be set larger than 1.800.000 milliseconds (corresponds to 30 minutes).
    #[serde(rename = "asyncResponseTimeout", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub async_response_timeout: Option<Option<i64>>,
    /// A JSON array of topic objects for which external tasks should be fetched. The returned tasks may be arbitrarily distributed among these topics. Each topic object has the following properties:
    #[serde(rename = "topics", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub topics: Option<Option<Vec<models::FetchExternalTaskTopicDto>>>,
    /// Apply sorting of the result
    #[serde(rename = "sorting", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub sorting: Option<Option<Vec<models::FetchExternalTasksDtoSortingInner>>>,
}

impl FetchExternalTasksDto {
    pub fn new(worker_id: String, max_tasks: Option<i32>) -> FetchExternalTasksDto {
        FetchExternalTasksDto {
            worker_id,
            max_tasks,
            use_priority: None,
            async_response_timeout: None,
            topics: None,
            sorting: None,
        }
    }
}

