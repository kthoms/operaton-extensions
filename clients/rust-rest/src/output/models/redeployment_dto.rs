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

/// RedeploymentDto : A JSON object with the following properties:
#[derive(Clone, Default, Debug, PartialEq, Serialize, Deserialize)]
pub struct RedeploymentDto {
    /// A list of deployment resource ids to re-deploy.
    #[serde(rename = "resourceIds", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub resource_ids: Option<Option<Vec<String>>>,
    /// A list of deployment resource names to re-deploy.
    #[serde(rename = "resourceNames", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub resource_names: Option<Option<Vec<String>>>,
    /// Sets the source of the deployment.
    #[serde(rename = "source", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub source: Option<Option<String>>,
}

impl RedeploymentDto {
    /// A JSON object with the following properties:
    pub fn new() -> RedeploymentDto {
        RedeploymentDto {
            resource_ids: None,
            resource_names: None,
            source: None,
        }
    }
}

