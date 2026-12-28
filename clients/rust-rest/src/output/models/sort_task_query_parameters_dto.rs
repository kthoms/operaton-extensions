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

/// SortTaskQueryParametersDto : Mandatory when `sortBy` is one of the following values: `processVariable`, `executionVariable`, `taskVariable`, `caseExecutionVariable` or `caseInstanceVariable`. Must be a JSON object with the properties `variable` and `type` where `variable` is a variable name and `type` is the name of a variable value type.
#[derive(Clone, Default, Debug, PartialEq, Serialize, Deserialize)]
pub struct SortTaskQueryParametersDto {
    /// The name of the variable to sort by.
    #[serde(rename = "variable", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variable: Option<Option<String>>,
    /// The name of the type of the variable value.
    #[serde(rename = "type", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub r#type: Option<Option<String>>,
}

impl SortTaskQueryParametersDto {
    /// Mandatory when `sortBy` is one of the following values: `processVariable`, `executionVariable`, `taskVariable`, `caseExecutionVariable` or `caseInstanceVariable`. Must be a JSON object with the properties `variable` and `type` where `variable` is a variable name and `type` is the name of a variable value type.
    pub fn new() -> SortTaskQueryParametersDto {
        SortTaskQueryParametersDto {
            variable: None,
            r#type: None,
        }
    }
}

