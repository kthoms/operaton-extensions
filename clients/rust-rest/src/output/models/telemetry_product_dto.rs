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
pub struct TelemetryProductDto {
    /// The name of the product (i.e., Operaton BPM Runtime).
    #[serde(rename = "name", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub name: Option<Option<String>>,
    /// The version of the process engine (i.e., 7.X.Y).
    #[serde(rename = "version", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub version: Option<Option<String>>,
    /// The edition of the product (i.e., either community or enterprise).
    #[serde(rename = "edition", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub edition: Option<Option<String>>,
    #[serde(rename = "internals", skip_serializing_if = "Option::is_none")]
    pub internals: Option<Box<models::TelemetryInternalsDto>>,
}

impl TelemetryProductDto {
    pub fn new() -> TelemetryProductDto {
        TelemetryProductDto {
            name: None,
            version: None,
            edition: None,
            internals: None,
        }
    }
}

