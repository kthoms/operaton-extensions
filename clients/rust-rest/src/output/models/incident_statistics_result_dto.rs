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
pub struct IncidentStatisticsResultDto {
    /// The type of the incident the number of incidents is aggregated for. See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/incidents/#incident-types) for a list of incident types.
    #[serde(rename = "incidentType", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub incident_type: Option<Option<String>>,
    /// The total number of incidents for the corresponding incident type.
    #[serde(rename = "incidentCount", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub incident_count: Option<Option<i32>>,
}

impl IncidentStatisticsResultDto {
    pub fn new() -> IncidentStatisticsResultDto {
        IncidentStatisticsResultDto {
            incident_type: None,
            incident_count: None,
        }
    }
}

