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
pub struct SignalDto {
    /// The name of the signal to deliver.  **Note**: This property is mandatory.
    #[serde(rename = "name", skip_serializing_if = "Option::is_none")]
    pub name: Option<String>,
    /// Optionally specifies a single execution which is notified by the signal.  **Note**: If no execution id is defined the signal is broadcasted to all subscribed handlers. 
    #[serde(rename = "executionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub execution_id: Option<Option<String>>,
    /// A JSON object containing variable key-value pairs. Each key is a variable name and each value a JSON variable value object.
    #[serde(rename = "variables", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variables: Option<Option<std::collections::HashMap<String, models::VariableValueDto>>>,
    /// Specifies a tenant to deliver the signal. The signal can only be received on executions or process definitions which belongs to the given tenant.  **Note**: Cannot be used in combination with executionId.
    #[serde(rename = "tenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id: Option<Option<String>>,
    /// If true the signal can only be received on executions or process definitions which belongs to no tenant. Value may not be false as this is the default behavior.  **Note**: Cannot be used in combination with `executionId`.
    #[serde(rename = "withoutTenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub without_tenant_id: Option<Option<bool>>,
}

impl SignalDto {
    pub fn new() -> SignalDto {
        SignalDto {
            name: None,
            execution_id: None,
            variables: None,
            tenant_id: None,
            without_tenant_id: None,
        }
    }
}

