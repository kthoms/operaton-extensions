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
pub struct ProblemDto {
    /// The message of the problem.
    #[serde(rename = "message", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub message: Option<Option<String>>,
    /// The line where the problem occurred.
    #[serde(rename = "line", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub line: Option<Option<i32>>,
    /// The column where the problem occurred.
    #[serde(rename = "column", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub column: Option<Option<i32>>,
    /// The main element id where the problem occurred.
    #[serde(rename = "mainElementId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub main_element_id: Option<Option<String>>,
    /// A list of element id affected by the problem.
    #[serde(rename = "elementIds", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub element_ids: Option<Option<Vec<String>>>,
}

impl ProblemDto {
    pub fn new() -> ProblemDto {
        ProblemDto {
            message: None,
            line: None,
            column: None,
            main_element_id: None,
            element_ids: None,
        }
    }
}

