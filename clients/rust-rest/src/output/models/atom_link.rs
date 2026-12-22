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
pub struct AtomLink {
    /// The relation of the link to the object that belongs to.
    #[serde(rename = "rel", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub rel: Option<Option<String>>,
    /// The url of the link.
    #[serde(rename = "href", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub href: Option<Option<String>>,
    /// The http method.
    #[serde(rename = "method", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub method: Option<Option<String>>,
}

impl AtomLink {
    pub fn new() -> AtomLink {
        AtomLink {
            rel: None,
            href: None,
            method: None,
        }
    }
}

