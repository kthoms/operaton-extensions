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
pub struct MissingAuthorizationDto {
    /// The permission name that the user is missing.
    #[serde(rename = "permissionName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub permission_name: Option<Option<String>>,
    /// The name of the resource that the user is missing permission for.
    #[serde(rename = "resourceName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub resource_name: Option<Option<String>>,
    /// The id of the resource that the user is missing permission for.
    #[serde(rename = "resourceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub resource_id: Option<Option<String>>,
}

impl MissingAuthorizationDto {
    pub fn new() -> MissingAuthorizationDto {
        MissingAuthorizationDto {
            permission_name: None,
            resource_name: None,
            resource_id: None,
        }
    }
}

