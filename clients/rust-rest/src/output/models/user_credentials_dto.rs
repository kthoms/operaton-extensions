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

#[derive(Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct UserCredentialsDto {
    /// The users new password.
    #[serde(rename = "password", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub password: Option<Option<String>>,
    /// The password of the authenticated user who changes the password of the user (i.e., the user with passed id as path parameter).
    #[serde(rename = "authenticatedUserPassword", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub authenticated_user_password: Option<Option<String>>,
}

impl UserCredentialsDto {
    pub fn new() -> UserCredentialsDto {
        UserCredentialsDto {
            password: None,
            authenticated_user_password: None,
        }
    }
}


impl std::fmt::Debug for UserCredentialsDto {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("UserCredentialsDto")
            .field("password", &self.password.as_ref().map(|_| "[REDACTED]"))
            .field("authenticated_user_password", &self.authenticated_user_password.as_ref().map(|_| "[REDACTED]"))
            .finish()
    }
}
