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
pub struct CheckPasswordPolicyResultDto {
    /// An array of password policy rules. Each element of the array is representing one rule of the policy.
    #[serde(rename = "rules", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub rules: Option<Option<Vec<models::PasswordPolicyRuleDto>>>,
    /// `true` if the password is compliant with the policy, otherwise `false`.
    #[serde(rename = "valid", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub valid: Option<Option<bool>>,
}

impl CheckPasswordPolicyResultDto {
    pub fn new() -> CheckPasswordPolicyResultDto {
        CheckPasswordPolicyResultDto {
            rules: None,
            valid: None,
        }
    }
}

