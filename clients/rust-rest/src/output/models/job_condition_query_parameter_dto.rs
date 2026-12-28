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
pub struct JobConditionQueryParameterDto {
    /// Comparison operator to be used.
    #[serde(rename = "operator", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub operator: Option<Option<Operator>>,
    /// Date value to compare with.
    #[serde(rename = "value", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub value: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
}

impl JobConditionQueryParameterDto {
    pub fn new() -> JobConditionQueryParameterDto {
        JobConditionQueryParameterDto {
            operator: None,
            value: None,
        }
    }
}
/// Comparison operator to be used.
#[derive(Clone, Debug, Eq, PartialEq, Ord, PartialOrd, Hash, Serialize, Deserialize)]
pub enum Operator {
    #[serde(rename = "gt")]
    Gt,
    #[serde(rename = "lt")]
    Lt,
    /// A value that this version of the client does not know, as the engine sent it.
    #[serde(untagged)]
    Unknown(String),
}

impl Default for Operator {
    fn default() -> Operator {
        Self::Gt
    }
}

