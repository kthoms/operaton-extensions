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

/// ActivityInstanceIncidentDto : An activity instance, incident pair.
#[derive(Clone, Default, Debug, PartialEq, Serialize, Deserialize)]
pub struct ActivityInstanceIncidentDto {
    /// The id of the incident.
    #[serde(rename = "id", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub id: Option<Option<String>>,
    /// The activity id in which the incident happened.
    #[serde(rename = "activityId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_id: Option<Option<String>>,
}

impl ActivityInstanceIncidentDto {
    /// An activity instance, incident pair.
    pub fn new() -> ActivityInstanceIncidentDto {
        ActivityInstanceIncidentDto {
            id: None,
            activity_id: None,
        }
    }
}

