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
pub struct OperatonFormRef {
    /// The key of the Operaton Form.
    #[serde(rename = "key", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub key: Option<Option<String>>,
    /// The binding of the Operaton Form. Can be `latest`, `deployment` or `version`.
    #[serde(rename = "binding", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub binding: Option<Option<String>>,
    /// The specific version of a Operaton Form. This property is only set if `binding` is `version`.
    #[serde(rename = "version", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub version: Option<Option<i32>>,
}

impl OperatonFormRef {
    pub fn new() -> OperatonFormRef {
        OperatonFormRef {
            key: None,
            binding: None,
            version: None,
        }
    }
}

