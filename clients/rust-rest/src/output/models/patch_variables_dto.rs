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
pub struct PatchVariablesDto {
    /// A JSON object containing variable key-value pairs.
    #[serde(rename = "modifications", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub modifications: Option<Option<std::collections::HashMap<String, models::VariableValueDto>>>,
    /// An array of String keys of variables to be deleted.
    #[serde(rename = "deletions", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub deletions: Option<Option<Vec<String>>>,
}

impl PatchVariablesDto {
    pub fn new() -> PatchVariablesDto {
        PatchVariablesDto {
            modifications: None,
            deletions: None,
        }
    }
}

