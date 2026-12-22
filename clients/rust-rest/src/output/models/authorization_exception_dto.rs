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
pub struct AuthorizationExceptionDto {
    /// An exception class indicating the occurred error.
    #[serde(rename = "type", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub r#type: Option<Option<String>>,
    /// A detailed message of the error.
    #[serde(rename = "message", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub message: Option<Option<String>>,
    /// The code allows your client application to identify the error in an automated fashion. You can look up the meaning of all built-in codes and learn how to add custom codes in the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/error-handling/#exception-codes).
    #[serde(rename = "code", skip_serializing_if = "Option::is_none")]
    pub code: Option<f64>,
    /// The id of the user that does not have expected permissions
    #[serde(rename = "userId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub user_id: Option<Option<String>>,
    /// 
    #[serde(rename = "missingAuthorizations", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub missing_authorizations: Option<Option<Vec<models::MissingAuthorizationDto>>>,
}

impl AuthorizationExceptionDto {
    pub fn new() -> AuthorizationExceptionDto {
        AuthorizationExceptionDto {
            r#type: None,
            message: None,
            code: None,
            user_id: None,
            missing_authorizations: None,
        }
    }
}

