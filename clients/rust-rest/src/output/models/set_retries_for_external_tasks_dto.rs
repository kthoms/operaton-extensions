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
pub struct SetRetriesForExternalTasksDto {
    /// The number of retries to set for the external task.  Must be >= 0. If this is 0, an incident is created and the task cannot be fetched anymore unless the retries are increased again. Can not be null.
    #[serde(rename = "retries", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub retries: Option<Option<i32>>,
    /// The ids of the external tasks to set the number of retries for.
    #[serde(rename = "externalTaskIds", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub external_task_ids: Option<Option<Vec<String>>>,
    /// The ids of process instances containing the tasks to set the number of retries for.
    #[serde(rename = "processInstanceIds", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_ids: Option<Option<Vec<String>>>,
    #[serde(rename = "externalTaskQuery", skip_serializing_if = "Option::is_none")]
    pub external_task_query: Option<Box<models::ExternalTaskQueryDto>>,
    #[serde(rename = "processInstanceQuery", skip_serializing_if = "Option::is_none")]
    pub process_instance_query: Option<Box<models::ProcessInstanceQueryDto>>,
    #[serde(rename = "historicProcessInstanceQuery", skip_serializing_if = "Option::is_none")]
    pub historic_process_instance_query: Option<Box<models::HistoricProcessInstanceQueryDto>>,
}

impl SetRetriesForExternalTasksDto {
    pub fn new() -> SetRetriesForExternalTasksDto {
        SetRetriesForExternalTasksDto {
            retries: None,
            external_task_ids: None,
            process_instance_ids: None,
            external_task_query: None,
            process_instance_query: None,
            historic_process_instance_query: None,
        }
    }
}

