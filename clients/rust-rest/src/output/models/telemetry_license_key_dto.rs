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
pub struct TelemetryLicenseKeyDto {
    /// The name of the customer the license was issued for.
    #[serde(rename = "customer", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub customer: Option<Option<String>>,
    /// The license type.
    #[serde(rename = "type", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub r#type: Option<Option<String>>,
    /// The expiration date of the license.
    #[serde(rename = "valid-until", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub valid_until: Option<Option<chrono::NaiveDate>>,
    /// Flag that indicates if the license is unlimited.
    #[serde(rename = "unlimited", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub unlimited: Option<Option<bool>>,
    /// A map of features included in the license.
    #[serde(rename = "features", skip_serializing_if = "Option::is_none")]
    pub features: Option<std::collections::HashMap<String, String>>,
    /// The raw license information.
    #[serde(rename = "raw", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub raw: Option<Option<String>>,
}

impl TelemetryLicenseKeyDto {
    pub fn new() -> TelemetryLicenseKeyDto {
        TelemetryLicenseKeyDto {
            customer: None,
            r#type: None,
            valid_until: None,
            unlimited: None,
            features: None,
            raw: None,
        }
    }
}

