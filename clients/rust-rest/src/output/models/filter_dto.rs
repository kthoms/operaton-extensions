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
pub struct FilterDto {
    /// The id of the filter.
    #[serde(rename = "id", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub id: Option<Option<String>>,
    /// The resource type of the filter.
    #[serde(rename = "resourceType", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub resource_type: Option<Option<String>>,
    /// The name of the filter.
    #[serde(rename = "name", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub name: Option<Option<String>>,
    /// The user id of the owner of the filter.
    #[serde(rename = "owner", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub owner: Option<Option<String>>,
    /// The query of the filter as a JSON object.
    #[serde(rename = "query", skip_serializing_if = "Option::is_none")]
    pub query: Option<serde_json::Value>,
    /// The properties of a filter as a JSON object.
    #[serde(rename = "properties", skip_serializing_if = "Option::is_none")]
    pub properties: Option<serde_json::Value>,
    ///  The number of items matched by the filter itself. Note: Only exists if the query parameter `itemCount` was set to `true`
    #[serde(rename = "itemCount", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub item_count: Option<Option<i64>>,
}

impl FilterDto {
    pub fn new() -> FilterDto {
        FilterDto {
            id: None,
            resource_type: None,
            name: None,
            owner: None,
            query: None,
            properties: None,
            item_count: None,
        }
    }
}

