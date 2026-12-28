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
pub struct CheckPasswordPolicyRuleDto {
    /// A placeholder string that contains the name of a password policy rule.
    #[serde(rename = "placeholder", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub placeholder: Option<Option<String>>,
    /// A map that describes the characteristics of a password policy rule, such as the minimum number of digits.
    #[serde(rename = "parameter", skip_serializing_if = "Option::is_none")]
    pub parameter: Option<std::collections::HashMap<String, String>>,
    /// `true` if the password is compliant with this rule, otherwise `false`.
    #[serde(rename = "valid", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub valid: Option<Option<bool>>,
}

impl CheckPasswordPolicyRuleDto {
    pub fn new() -> CheckPasswordPolicyRuleDto {
        CheckPasswordPolicyRuleDto {
            placeholder: None,
            parameter: None,
            valid: None,
        }
    }
}

