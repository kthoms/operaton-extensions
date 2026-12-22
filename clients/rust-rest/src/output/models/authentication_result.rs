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
pub struct AuthenticationResult {
    /// An id of authenticated user.
    #[serde(rename = "authenticatedUser", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub authenticated_user: Option<Option<String>>,
    /// A flag indicating if user is authenticated.
    #[serde(rename = "authenticated", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub authenticated: Option<Option<bool>>,
    /// Will be null.
    #[serde(rename = "tenants", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenants: Option<Option<Vec<String>>>,
    /// Will be null.
    #[serde(rename = "groups", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub groups: Option<Option<Vec<String>>>,
}

impl AuthenticationResult {
    pub fn new() -> AuthenticationResult {
        AuthenticationResult {
            authenticated_user: None,
            authenticated: None,
            tenants: None,
            groups: None,
        }
    }
}

