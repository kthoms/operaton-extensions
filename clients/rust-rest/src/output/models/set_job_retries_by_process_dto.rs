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
pub struct SetJobRetriesByProcessDto {
    /// A list of job ids to set retries for.
    #[serde(rename = "jobIds", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub job_ids: Option<Option<Vec<String>>>,
    #[serde(rename = "jobQuery", skip_serializing_if = "Option::is_none")]
    pub job_query: Option<Box<models::JobQueryDto>>,
    /// The due date to set for the job. A due date indicates when this job is ready for execution. Jobs with due dates in the past will be scheduled for execution.
    #[serde(rename = "dueDate", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub due_date: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The number of retries to set for the resource.  Must be >= 0. If this is 0, an incident is created and the task, or job, cannot be fetched, or acquired anymore unless the retries are increased again. Can not be null.
    #[serde(rename = "retries", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub retries: Option<Option<i32>>,
    /// A list of process instance ids to fetch jobs, for which retries will be set.
    #[serde(rename = "processInstances", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instances: Option<Option<Vec<String>>>,
    #[serde(rename = "processInstanceQuery", skip_serializing_if = "Option::is_none")]
    pub process_instance_query: Option<Box<models::ProcessInstanceQueryDto>>,
    #[serde(rename = "historicProcessInstanceQuery", skip_serializing_if = "Option::is_none")]
    pub historic_process_instance_query: Option<Box<models::HistoricProcessInstanceQueryDto>>,
}

impl SetJobRetriesByProcessDto {
    pub fn new() -> SetJobRetriesByProcessDto {
        SetJobRetriesByProcessDto {
            job_ids: None,
            job_query: None,
            due_date: None,
            retries: None,
            process_instances: None,
            process_instance_query: None,
            historic_process_instance_query: None,
        }
    }
}

