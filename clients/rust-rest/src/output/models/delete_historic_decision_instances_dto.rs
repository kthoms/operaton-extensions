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
pub struct DeleteHistoricDecisionInstancesDto {
    /// A list of historic decision instance ids to delete.
    #[serde(rename = "historicDecisionInstanceIds", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub historic_decision_instance_ids: Option<Option<Vec<String>>>,
    #[serde(rename = "historicDecisionInstanceQuery", skip_serializing_if = "Option::is_none")]
    pub historic_decision_instance_query: Option<Box<models::HistoricDecisionInstanceQueryDto>>,
    /// A string with delete reason.
    #[serde(rename = "deleteReason", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub delete_reason: Option<Option<String>>,
}

impl DeleteHistoricDecisionInstancesDto {
    pub fn new() -> DeleteHistoricDecisionInstancesDto {
        DeleteHistoricDecisionInstancesDto {
            historic_decision_instance_ids: None,
            historic_decision_instance_query: None,
            delete_reason: None,
        }
    }
}

