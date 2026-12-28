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
pub struct DeploymentWithDefinitionsDto {
    /// The id of the deployment.
    #[serde(rename = "id", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub id: Option<Option<String>>,
    /// The tenant id of the deployment.
    #[serde(rename = "tenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id: Option<Option<String>>,
    /// The time when the deployment was created.
    #[serde(rename = "deploymentTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub deployment_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The source of the deployment.
    #[serde(rename = "source", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub source: Option<Option<String>>,
    /// The name of the deployment.
    #[serde(rename = "name", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub name: Option<Option<String>>,
    /// The links associated to this resource, with `method`, `href` and `rel`.
    #[serde(rename = "links", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub links: Option<Option<Vec<models::AtomLink>>>,
    /// A JSON Object containing a property for each of the process definitions, which are successfully deployed with that deployment. The key is the process definition id, the value is a JSON Object corresponding to the process definition.
    #[serde(rename = "deployedProcessDefinitions", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub deployed_process_definitions: Option<Option<std::collections::HashMap<String, models::ProcessDefinitionDto>>>,
    /// A JSON Object containing a property for each of the decision definitions, which are successfully deployed with that deployment. The key is the decision definition id, the value is a JSON Object corresponding to the decision definition.
    #[serde(rename = "deployedDecisionDefinitions", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub deployed_decision_definitions: Option<Option<std::collections::HashMap<String, models::DecisionDefinitionDto>>>,
    /// A JSON Object containing a property for each of the decision requirements definitions, which are successfully deployed with that deployment. The key is the decision requirements definition id, the value is a JSON Object corresponding to the decision requirements definition.
    #[serde(rename = "deployedDecisionRequirementsDefinitions", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub deployed_decision_requirements_definitions: Option<Option<std::collections::HashMap<String, models::DecisionRequirementsDefinitionDto>>>,
    /// A JSON Object containing a property for each of the case definitions, which are successfully deployed with that deployment. The key is the case definition id, the value is a JSON Object corresponding to the case definition.
    #[serde(rename = "deployedCaseDefinitions", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub deployed_case_definitions: Option<Option<std::collections::HashMap<String, models::CaseDefinitionDto>>>,
}

impl DeploymentWithDefinitionsDto {
    pub fn new() -> DeploymentWithDefinitionsDto {
        DeploymentWithDefinitionsDto {
            id: None,
            tenant_id: None,
            deployment_time: None,
            source: None,
            name: None,
            links: None,
            deployed_process_definitions: None,
            deployed_decision_definitions: None,
            deployed_decision_requirements_definitions: None,
            deployed_case_definitions: None,
        }
    }
}

