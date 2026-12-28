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
pub struct TelemetryDataDto {
    /// An id which is unique for each installation of Operaton. It is stored once per database so all engines connected to the same database will have the same installation ID. The ID is used to identify a single installation of Operaton.
    #[serde(rename = "installation", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub installation: Option<Option<String>>,
    #[serde(rename = "product", skip_serializing_if = "Option::is_none")]
    pub product: Option<Box<models::TelemetryProductDto>>,
}

impl TelemetryDataDto {
    pub fn new() -> TelemetryDataDto {
        TelemetryDataDto {
            installation: None,
            product: None,
        }
    }
}

