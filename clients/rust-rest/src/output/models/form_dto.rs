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
pub struct FormDto {
    /// The form key.
    #[serde(rename = "key", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub key: Option<Option<String>>,
    #[serde(rename = "operatonFormRef", skip_serializing_if = "Option::is_none")]
    pub operaton_form_ref: Option<Box<models::OperatonFormRef>>,
    /// The context path of the process application. If the task (or the process definition) does not belong to a process application deployment or a process definition at all, this property is not set.
    #[serde(rename = "contextPath", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub context_path: Option<Option<String>>,
}

impl FormDto {
    pub fn new() -> FormDto {
        FormDto {
            key: None,
            operaton_form_ref: None,
            context_path: None,
        }
    }
}

