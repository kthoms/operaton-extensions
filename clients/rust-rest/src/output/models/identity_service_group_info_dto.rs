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
pub struct IdentityServiceGroupInfoDto {
    /// An array of group objects.
    #[serde(rename = "groups", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub groups: Option<Option<Vec<models::IdentityServiceGroupDto>>>,
    /// An array that contains all users that are member in one of the groups.
    #[serde(rename = "groupUsers", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub group_users: Option<Option<Vec<models::IdentityServiceUserDto>>>,
}

impl IdentityServiceGroupInfoDto {
    pub fn new() -> IdentityServiceGroupInfoDto {
        IdentityServiceGroupInfoDto {
            groups: None,
            group_users: None,
        }
    }
}

