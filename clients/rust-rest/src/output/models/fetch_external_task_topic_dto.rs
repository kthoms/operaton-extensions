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
pub struct FetchExternalTaskTopicDto {
    /// **Mandatory.** The topic's name.
    #[serde(rename = "topicName")]
    pub topic_name: String,
    /// **Mandatory.** The duration to lock the external tasks for in milliseconds.
    #[serde(rename = "lockDuration", deserialize_with = "Option::deserialize")]
    pub lock_duration: Option<i64>,
    /// A JSON array of `String` values that represent variable names. For each result task belonging to this topic, the given variables are returned as well if they are accessible from the external task's execution. If not provided - all variables will be fetched.
    #[serde(rename = "variables", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variables: Option<Option<Vec<String>>>,
    /// If `true` only local variables will be fetched.
    #[serde(rename = "localVariables", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub local_variables: Option<Option<bool>>,
    /// A `String` value which enables the filtering of tasks based on process instance business key.
    #[serde(rename = "businessKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub business_key: Option<Option<String>>,
    /// Filter tasks based on process definition id.
    #[serde(rename = "processDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_id: Option<Option<String>>,
    /// Filter tasks based on process definition ids.
    #[serde(rename = "processDefinitionIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_id_in: Option<Option<Vec<String>>>,
    /// Filter tasks based on process definition key.
    #[serde(rename = "processDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_key: Option<Option<String>>,
    /// Filter tasks based on process definition keys.
    #[serde(rename = "processDefinitionKeyIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_key_in: Option<Option<Vec<String>>>,
    /// Filter tasks based on process definition version tag.
    #[serde(rename = "processDefinitionVersionTag", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_version_tag: Option<Option<String>>,
    /// Filter tasks without tenant id.
    #[serde(rename = "withoutTenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub without_tenant_id: Option<Option<bool>>,
    /// Filter tasks based on tenant ids.
    #[serde(rename = "tenantIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id_in: Option<Option<Vec<String>>>,
    /// A `JSON` object used for filtering tasks based on process instance variable values. A property name of the object represents a process variable name, while the property value represents the process variable value to filter tasks by.
    #[serde(rename = "processVariables", skip_serializing_if = "Option::is_none")]
    pub process_variables: Option<std::collections::HashMap<String, serde_json::Value>>,
    /// Determines whether serializable variable values (typically variables that store custom Java objects) should be deserialized on server side (default `false`).  If set to `true`, a serializable variable will be deserialized on server side and transformed to JSON using [Jackson's](https://github.com/FasterXML/jackson) POJO/bean property introspection feature. Note that this requires the Java classes of the variable value to be on the REST API's classpath.  If set to `false`, a serializable variable will be returned in its serialized format. For example, a variable that is serialized as XML will be returned as a JSON string containing XML.
    #[serde(rename = "deserializeValues", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub deserialize_values: Option<Option<bool>>,
    /// Determines whether custom extension properties defined in the BPMN activity of the external task (e.g. via the Extensions tab in the Operaton modeler) should be included in the response. Default: false
    #[serde(rename = "includeExtensionProperties", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub include_extension_properties: Option<Option<bool>>,
}

impl FetchExternalTaskTopicDto {
    pub fn new(topic_name: String, lock_duration: Option<i64>) -> FetchExternalTaskTopicDto {
        FetchExternalTaskTopicDto {
            topic_name,
            lock_duration,
            variables: None,
            local_variables: None,
            business_key: None,
            process_definition_id: None,
            process_definition_id_in: None,
            process_definition_key: None,
            process_definition_key_in: None,
            process_definition_version_tag: None,
            without_tenant_id: None,
            tenant_id_in: None,
            process_variables: None,
            deserialize_values: None,
            include_extension_properties: None,
        }
    }
}

