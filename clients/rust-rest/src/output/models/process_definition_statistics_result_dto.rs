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
pub struct ProcessDefinitionStatisticsResultDto {
    /// The id of the process definition the results are aggregated for.
    #[serde(rename = "id", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub id: Option<Option<String>>,
    /// The total number of running process instances of this process definition.
    #[serde(rename = "instances", skip_serializing_if = "Option::is_none")]
    pub instances: Option<i32>,
    /// The total number of failed jobs for the running instances. **Note**: Will be `0` (not `null`), if failed jobs were excluded.
    #[serde(rename = "failedJobs", skip_serializing_if = "Option::is_none")]
    pub failed_jobs: Option<i32>,
    /// Each item in the resulting array is an object which contains `incidentType` and `incidentCount`. **Note**: Will be an empty array, if `incidents` or `incidentsForType` were excluded. Furthermore, the array will be also empty if no incidents were found.
    #[serde(rename = "incidents", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub incidents: Option<Option<Vec<models::IncidentStatisticsResultDto>>>,
    /// The fully qualified class name of the data transfer object class. The class name might change in future releases.
    #[serde(rename = "@class", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub at_class: Option<Option<String>>,
    #[serde(rename = "definition", skip_serializing_if = "Option::is_none")]
    pub definition: Option<Box<models::ProcessDefinitionDto>>,
}

impl ProcessDefinitionStatisticsResultDto {
    pub fn new() -> ProcessDefinitionStatisticsResultDto {
        ProcessDefinitionStatisticsResultDto {
            id: None,
            instances: None,
            failed_jobs: None,
            incidents: None,
            at_class: None,
            definition: None,
        }
    }
}

