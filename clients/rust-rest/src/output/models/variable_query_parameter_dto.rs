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
pub struct VariableQueryParameterDto {
    /// Comparison operator to be used. `notLike` is not supported by all endpoints.
    #[serde(rename = "operator", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub operator: Option<Option<Operator>>,
    /// Can be any value - string, number, boolean, array or object.  **Note**: Not every endpoint supports every type.
    #[serde(rename = "value", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub value: Option<Option<serde_json::Value>>,
    /// Variable name
    #[serde(rename = "name", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub name: Option<Option<String>>,
}

impl VariableQueryParameterDto {
    pub fn new() -> VariableQueryParameterDto {
        VariableQueryParameterDto {
            operator: None,
            value: None,
            name: None,
        }
    }
}
/// Comparison operator to be used. `notLike` is not supported by all endpoints.
#[derive(Clone, Debug, Eq, PartialEq, Ord, PartialOrd, Hash, Serialize, Deserialize)]
pub enum Operator {
    #[serde(rename = "eq")]
    Eq,
    #[serde(rename = "neq")]
    Neq,
    #[serde(rename = "gt")]
    Gt,
    #[serde(rename = "gteq")]
    Gteq,
    #[serde(rename = "lt")]
    Lt,
    #[serde(rename = "lteq")]
    Lteq,
    #[serde(rename = "like")]
    Like,
    #[serde(rename = "notLike")]
    NotLike,
    /// A value that this version of the client does not know, as the engine sent it.
    #[serde(untagged)]
    Unknown(String),
}

impl Default for Operator {
    fn default() -> Operator {
        Self::Eq
    }
}

