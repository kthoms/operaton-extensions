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
pub struct DecisionDefinitionDto {
    /// The id of the decision definition
    #[serde(rename = "id", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub id: Option<Option<String>>,
    /// The key of the decision definition, i.e., the id of the DMN 1.0 XML decision definition.
    #[serde(rename = "key", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub key: Option<Option<String>>,
    /// The category of the decision definition.
    #[serde(rename = "category", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub category: Option<Option<String>>,
    /// The name of the decision definition.
    #[serde(rename = "name", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub name: Option<Option<String>>,
    /// The version of the decision definition that the engine assigned to it.
    #[serde(rename = "version", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub version: Option<Option<i32>>,
    /// The file name of the decision definition.
    #[serde(rename = "resource", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub resource: Option<Option<String>>,
    /// The deployment id of the decision definition.
    #[serde(rename = "deploymentId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub deployment_id: Option<Option<String>>,
    /// The tenant id of the decision definition.
    #[serde(rename = "tenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id: Option<Option<String>>,
    /// The id of the decision requirements definition this decision definition belongs to.
    #[serde(rename = "decisionRequirementsDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub decision_requirements_definition_id: Option<Option<String>>,
    /// The key of the decision requirements definition this decision definition belongs to.
    #[serde(rename = "decisionRequirementsDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub decision_requirements_definition_key: Option<Option<String>>,
    /// History time to live value of the decision definition. Is used within [History cleanup](https://docs.operaton.org/docs/documentation/user-guide/process-engine/history/history-cleanup).
    #[serde(rename = "historyTimeToLive", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub history_time_to_live: Option<Option<i32>>,
    /// The version tag of the decision definition.
    #[serde(rename = "versionTag", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub version_tag: Option<Option<String>>,
}

impl DecisionDefinitionDto {
    pub fn new() -> DecisionDefinitionDto {
        DecisionDefinitionDto {
            id: None,
            key: None,
            category: None,
            name: None,
            version: None,
            resource: None,
            deployment_id: None,
            tenant_id: None,
            decision_requirements_definition_id: None,
            decision_requirements_definition_key: None,
            history_time_to_live: None,
            version_tag: None,
        }
    }
}

