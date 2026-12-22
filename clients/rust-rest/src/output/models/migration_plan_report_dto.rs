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
pub struct MigrationPlanReportDto {
    /// The list of instruction validation reports. If no validation errors are detected it is an empty list.
    #[serde(rename = "instructionReports", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub instruction_reports: Option<Option<Vec<models::MigrationInstructionValidationReportDto>>>,
    /// A map of variable reports. Each key is a variable name and each value a JSON object consisting of the variable's type, value, value info object and a list of failures.
    #[serde(rename = "variableReports", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variable_reports: Option<Option<std::collections::HashMap<String, models::MigrationVariableValidationReportDto>>>,
}

impl MigrationPlanReportDto {
    pub fn new() -> MigrationPlanReportDto {
        MigrationPlanReportDto {
            instruction_reports: None,
            variable_reports: None,
        }
    }
}

