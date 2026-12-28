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
pub struct TelemetryInternalsDto {
    #[serde(rename = "database", skip_serializing_if = "Option::is_none")]
    pub database: Option<Box<models::AbstractVendorVersionInformationDto>>,
    #[serde(rename = "application-server", skip_serializing_if = "Option::is_none")]
    pub application_server: Option<Box<models::AbstractVendorVersionInformationDto>>,
    /// List of Operaton integrations used (e.g., Operaton Spring Boot Starter, Operaton Run, WildFly/JBoss subsystem, Operaton EJB).
    #[serde(rename = "operaton-integration", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub operaton_integration: Option<Option<Vec<String>>>,
    /// The count of executed commands after the last retrieved data.
    #[serde(rename = "commands", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub commands: Option<Option<std::collections::HashMap<String, models::TelemetryCountDto>>>,
    /// The collected metrics are the number of root process instance executions started, the number of activity instances started or also known as flow node instances, and the number of executed decision instances and elements.
    #[serde(rename = "metrics", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub metrics: Option<Option<std::collections::HashMap<String, models::TelemetryCountDto>>>,
    /// The webapps enabled in this installation of Operaton.
    #[serde(rename = "webapps", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub webapps: Option<Option<Vec<String>>>,
    #[serde(rename = "jdk", skip_serializing_if = "Option::is_none")]
    pub jdk: Option<Box<models::AbstractVendorVersionInformationDto>>,
    /// The date when the engine started to collect local diagnostics data, such as command executions and metrics. Fetching diagnostics data through the compatibility telemetry endpoint does not reset the counters or this timestamp. The date is in the format <code>YYYY-MM-DD'T'HH:mm:ss.SSSZ</code>.
    #[serde(rename = "data-collection-start-date", default, with = "crate::dates::option", skip_serializing_if = "Option::is_none")]
    pub data_collection_start_date: Option<chrono::DateTime<chrono::FixedOffset>>,
}

impl TelemetryInternalsDto {
    pub fn new() -> TelemetryInternalsDto {
        TelemetryInternalsDto {
            database: None,
            application_server: None,
            operaton_integration: None,
            commands: None,
            metrics: None,
            webapps: None,
            jdk: None,
            data_collection_start_date: None,
        }
    }
}

