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
pub struct MigrationPlanGenerationDto {
    /// The id of the source process definition for the migration.
    #[serde(rename = "sourceProcessDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub source_process_definition_id: Option<Option<String>>,
    /// The id of the target process definition for the migration.
    #[serde(rename = "targetProcessDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub target_process_definition_id: Option<Option<String>>,
    /// A boolean flag indicating whether instructions between events should be configured to update the event triggers.
    #[serde(rename = "updateEventTriggers", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub update_event_triggers: Option<Option<bool>>,
    /// A map of variables which will be set into the process instances' scope. Each key is a variable name and each value a JSON variable value object.
    #[serde(rename = "variables", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variables: Option<Option<std::collections::HashMap<String, models::VariableValueDto>>>,
}

impl MigrationPlanGenerationDto {
    pub fn new() -> MigrationPlanGenerationDto {
        MigrationPlanGenerationDto {
            source_process_definition_id: None,
            target_process_definition_id: None,
            update_event_triggers: None,
            variables: None,
        }
    }
}

