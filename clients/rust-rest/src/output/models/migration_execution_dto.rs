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
pub struct MigrationExecutionDto {
    #[serde(rename = "migrationPlan", skip_serializing_if = "Option::is_none")]
    pub migration_plan: Option<Box<models::MigrationPlanDto>>,
    /// A list of process instance ids to migrate.
    #[serde(rename = "processInstanceIds", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_ids: Option<Option<Vec<String>>>,
    #[serde(rename = "processInstanceQuery", skip_serializing_if = "Option::is_none")]
    pub process_instance_query: Option<Box<models::ProcessInstanceQueryDto>>,
    /// A boolean value to control whether execution listeners should be invoked during migration.
    #[serde(rename = "skipCustomListeners", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub skip_custom_listeners: Option<Option<bool>>,
    /// A boolean value to control whether input/output mappings should be executed during migration.
    #[serde(rename = "skipIoMappings", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub skip_io_mappings: Option<Option<bool>>,
}

impl MigrationExecutionDto {
    pub fn new() -> MigrationExecutionDto {
        MigrationExecutionDto {
            migration_plan: None,
            process_instance_ids: None,
            process_instance_query: None,
            skip_custom_listeners: None,
            skip_io_mappings: None,
        }
    }
}

