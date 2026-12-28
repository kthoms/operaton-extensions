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
pub struct LockedExternalTaskDto {
    /// The id of the activity that this external task belongs to.
    #[serde(rename = "activityId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_id: Option<Option<String>>,
    /// The id of the activity instance that the external task belongs to.
    #[serde(rename = "activityInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_instance_id: Option<Option<String>>,
    /// The full error message submitted with the latest reported failure executing this task;`null` if no failure was reported previously or if no error message was submitted
    #[serde(rename = "errorMessage", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub error_message: Option<Option<String>>,
    /// The error details submitted with the latest reported failure executing this task.`null` if no failure was reported previously or if no error details was submitted
    #[serde(rename = "errorDetails", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub error_details: Option<Option<String>>,
    /// The id of the execution that the external task belongs to.
    #[serde(rename = "executionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub execution_id: Option<Option<String>>,
    /// The id of the external task.
    #[serde(rename = "id", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub id: Option<Option<String>>,
    /// The date that the task's most recent lock expires or has expired.
    #[serde(rename = "lockExpirationTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub lock_expiration_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The id of the process definition the external task is defined in.
    #[serde(rename = "processDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_id: Option<Option<String>>,
    /// The key of the process definition the external task is defined in.
    #[serde(rename = "processDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_key: Option<Option<String>>,
    /// The version tag of the process definition the external task is defined in.
    #[serde(rename = "processDefinitionVersionTag", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_version_tag: Option<Option<String>>,
    /// The id of the process instance the external task belongs to.
    #[serde(rename = "processInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id: Option<Option<String>>,
    /// The id of the tenant the external task belongs to.
    #[serde(rename = "tenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id: Option<Option<String>>,
    /// The number of retries the task currently has left.
    #[serde(rename = "retries", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub retries: Option<Option<i32>>,
    /// Whether the process instance the external task belongs to is suspended.
    #[serde(rename = "suspended", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub suspended: Option<Option<bool>>,
    /// The id of the worker that posesses or posessed the most recent lock.
    #[serde(rename = "workerId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub worker_id: Option<Option<String>>,
    /// The priority of the external task.
    #[serde(rename = "priority", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub priority: Option<Option<i64>>,
    /// The topic name of the external task.
    #[serde(rename = "topicName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub topic_name: Option<Option<String>>,
    /// The business key of the process instance the external task belongs to.
    #[serde(rename = "businessKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub business_key: Option<Option<String>>,
    /// A JSON object containing a property for each of the requested variables. The key is the variable name, the value is a JSON object of serialized variable values with the following properties:
    #[serde(rename = "variables", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variables: Option<Option<std::collections::HashMap<String, models::VariableValueDto>>>,
    /// A JSON object containing a property for each extension property. The key is the property name, the value is the property value
    #[serde(rename = "extensionProperties", skip_serializing_if = "Option::is_none")]
    pub extension_properties: Option<std::collections::HashMap<String, String>>,
    /// The date that the task was created.
    #[serde(rename = "createTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub create_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
}

impl LockedExternalTaskDto {
    pub fn new() -> LockedExternalTaskDto {
        LockedExternalTaskDto {
            activity_id: None,
            activity_instance_id: None,
            error_message: None,
            error_details: None,
            execution_id: None,
            id: None,
            lock_expiration_time: None,
            process_definition_id: None,
            process_definition_key: None,
            process_definition_version_tag: None,
            process_instance_id: None,
            tenant_id: None,
            retries: None,
            suspended: None,
            worker_id: None,
            priority: None,
            topic_name: None,
            business_key: None,
            variables: None,
            extension_properties: None,
            create_time: None,
        }
    }
}

