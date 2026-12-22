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
pub struct AuthorizationCreateDto {
    /// The type of the authorization (0=global, 1=grant, 2=revoke). See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/authorization-service/#authorization-type) for more information about authorization types.
    #[serde(rename = "type", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub r#type: Option<Option<i32>>,
    /// An array of Strings holding the permissions provided by this authorization.
    #[serde(rename = "permissions", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub permissions: Option<Option<Vec<String>>>,
    /// The id of the user this authorization has been created for. The value `*` represents a global authorization ranging over all users.
    #[serde(rename = "userId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub user_id: Option<Option<String>>,
    /// The id of the group this authorization has been created for.
    #[serde(rename = "groupId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub group_id: Option<Option<String>>,
    /// An integer representing the resource type. See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/authorization-service/#resources) for a list of integer representations of resource types.
    #[serde(rename = "resourceType", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub resource_type: Option<Option<i32>>,
    /// The resource Id. The value `*` represents an authorization ranging over all instances of a resource.
    #[serde(rename = "resourceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub resource_id: Option<Option<String>>,
}

impl AuthorizationCreateDto {
    pub fn new() -> AuthorizationCreateDto {
        AuthorizationCreateDto {
            r#type: None,
            permissions: None,
            user_id: None,
            group_id: None,
            resource_type: None,
            resource_id: None,
        }
    }
}

