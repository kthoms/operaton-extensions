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
pub struct ProcessDefinitionDiagramDto {
    /// The id of the process definition.
    #[serde(rename = "id", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub id: Option<Option<String>>,
    /// An escaped XML string containing the XML that this definition was deployed with. Carriage returns, line feeds and quotation marks are escaped.
    #[serde(rename = "bpmn20Xml", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub bpmn20_xml: Option<Option<String>>,
}

impl ProcessDefinitionDiagramDto {
    pub fn new() -> ProcessDefinitionDiagramDto {
        ProcessDefinitionDiagramDto {
            id: None,
            bpmn20_xml: None,
        }
    }
}

