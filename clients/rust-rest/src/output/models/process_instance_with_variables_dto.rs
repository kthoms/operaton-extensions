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
pub struct ProcessInstanceWithVariablesDto {
    /// The id of the process instance.
    #[serde(rename = "id", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub id: Option<Option<String>>,
    /// The id of the process definition that this process instance belongs to.
    #[serde(rename = "definitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub definition_id: Option<Option<String>>,
    /// The key of the process definition that this process instance belongs to.
    #[serde(rename = "definitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub definition_key: Option<Option<String>>,
    /// The business key of the process instance.
    #[serde(rename = "businessKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub business_key: Option<Option<String>>,
    /// The id of the case instance associated with the process instance. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    #[serde(rename = "caseInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_instance_id: Option<Option<String>>,
    /// A flag indicating whether the process instance has ended or not. Deprecated: will always be false!
    #[serde(rename = "ended", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub ended: Option<Option<bool>>,
    /// A flag indicating whether the process instance is suspended or not.
    #[serde(rename = "suspended", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub suspended: Option<Option<bool>>,
    /// The tenant id of the process instance.
    #[serde(rename = "tenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id: Option<Option<String>>,
    /// The links associated to this resource, with `method`, `href` and `rel`.
    #[serde(rename = "links", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub links: Option<Option<Vec<models::AtomLink>>>,
    /// The id of the process instance.
    #[serde(rename = "variables", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variables: Option<Option<std::collections::HashMap<String, models::VariableValueDto>>>,
}

impl ProcessInstanceWithVariablesDto {
    pub fn new() -> ProcessInstanceWithVariablesDto {
        ProcessInstanceWithVariablesDto {
            id: None,
            definition_id: None,
            definition_key: None,
            business_key: None,
            case_instance_id: None,
            ended: None,
            suspended: None,
            tenant_id: None,
            links: None,
            variables: None,
        }
    }
}

