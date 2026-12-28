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
pub struct MigrationInstructionDto {
    /// The activity ids from the source process definition being mapped.
    #[serde(rename = "sourceActivityIds", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub source_activity_ids: Option<Option<Vec<String>>>,
    /// The activity ids from the target process definition being mapped.
    #[serde(rename = "targetActivityIds", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub target_activity_ids: Option<Option<Vec<String>>>,
    /// Configuration flag whether event triggers defined are going to be updated during migration.
    #[serde(rename = "updateEventTrigger", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub update_event_trigger: Option<Option<bool>>,
}

impl MigrationInstructionDto {
    pub fn new() -> MigrationInstructionDto {
        MigrationInstructionDto {
            source_activity_ids: None,
            target_activity_ids: None,
            update_event_trigger: None,
        }
    }
}

