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
pub struct CleanableHistoricDecisionInstanceReportResultDto {
    /// The id of the decision definition.
    #[serde(rename = "decisionDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub decision_definition_id: Option<Option<String>>,
    /// The key of the decision definition.
    #[serde(rename = "decisionDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub decision_definition_key: Option<Option<String>>,
    /// The name of the decision definition.
    #[serde(rename = "decisionDefinitionName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub decision_definition_name: Option<Option<String>>,
    /// The version of the decision definition.
    #[serde(rename = "decisionDefinitionVersion", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub decision_definition_version: Option<Option<i32>>,
    /// The history time to live of the decision definition.
    #[serde(rename = "historyTimeToLive", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub history_time_to_live: Option<Option<i32>>,
    /// The count of the finished historic decision instances.
    #[serde(rename = "finishedDecisionInstanceCount", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub finished_decision_instance_count: Option<Option<i64>>,
    /// The count of the cleanable historic decision instances, referring to history time to live.
    #[serde(rename = "cleanableDecisionInstanceCount", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub cleanable_decision_instance_count: Option<Option<i64>>,
    /// The tenant id of the decision definition.
    #[serde(rename = "tenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id: Option<Option<String>>,
}

impl CleanableHistoricDecisionInstanceReportResultDto {
    pub fn new() -> CleanableHistoricDecisionInstanceReportResultDto {
        CleanableHistoricDecisionInstanceReportResultDto {
            decision_definition_id: None,
            decision_definition_key: None,
            decision_definition_name: None,
            decision_definition_version: None,
            history_time_to_live: None,
            finished_decision_instance_count: None,
            cleanable_decision_instance_count: None,
            tenant_id: None,
        }
    }
}

