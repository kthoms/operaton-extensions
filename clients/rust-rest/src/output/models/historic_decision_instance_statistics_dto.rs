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
pub struct HistoricDecisionInstanceStatisticsDto {
    /// A key of decision definition.
    #[serde(rename = "decisionDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub decision_definition_key: Option<Option<String>>,
    /// A number of evaluation for decision definition.
    #[serde(rename = "evaluations", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub evaluations: Option<Option<i32>>,
}

impl HistoricDecisionInstanceStatisticsDto {
    pub fn new() -> HistoricDecisionInstanceStatisticsDto {
        HistoricDecisionInstanceStatisticsDto {
            decision_definition_key: None,
            evaluations: None,
        }
    }
}

