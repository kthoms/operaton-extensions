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

/// HistoricVariableInstanceQueryDto : A Historic Variable Instance instance query which defines a list of Historic Variable Instance instances
#[derive(Clone, Default, Debug, PartialEq, Serialize, Deserialize)]
pub struct HistoricVariableInstanceQueryDto {
    /// Filter by variable name.
    #[serde(rename = "variableName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variable_name: Option<Option<String>>,
    /// Restrict to variables with a name like the parameter.
    #[serde(rename = "variableNameLike", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variable_name_like: Option<Option<String>>,
    /// Filter by variable value. May be `String`, `Number` or `Boolean`.
    #[serde(rename = "variableValue", skip_serializing_if = "Option::is_none")]
    pub variable_value: Option<serde_json::Value>,
    /// Match the variable name provided in `variableName` and `variableNameLike` case- insensitively. If set to `true` **variableName** and **variablename** are treated as equal.
    #[serde(rename = "variableNamesIgnoreCase", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variable_names_ignore_case: Option<Option<bool>>,
    /// Match the variable value provided in `variableValue` case-insensitively. If set to `true` **variableValue** and **variablevalue** are treated as equal.
    #[serde(rename = "variableValuesIgnoreCase", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variable_values_ignore_case: Option<Option<bool>>,
    /// Only include historic variable instances which belong to one of the passed and comma- separated variable types. A list of all supported variable types can be found [here](https://docs.operaton.org/docs/documentation/user-guide/process-engine/variables/#supported-variable-values). **Note:** All non-primitive variables are associated with the type 'serializable'.
    #[serde(rename = "variableTypeIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variable_type_in: Option<Option<Vec<String>>>,
    /// Include variables that has already been deleted during the execution.
    #[serde(rename = "includeDeleted", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub include_deleted: Option<Option<bool>>,
    /// Filter by the process instance the variable belongs to.
    #[serde(rename = "processInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id: Option<Option<String>>,
    /// Only include historic variable instances which belong to one of the passed  process instance ids.
    #[serde(rename = "processInstanceIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id_in: Option<Option<Vec<String>>>,
    /// Filter by the process definition the variable belongs to.
    #[serde(rename = "processDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_id: Option<Option<String>>,
    /// Filter by a key of the process definition the variable belongs to.
    #[serde(rename = "processDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_key: Option<Option<String>>,
    /// Only include historic variable instances which belong to one of the passed and  execution ids.
    #[serde(rename = "executionIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub execution_id_in: Option<Option<Vec<String>>>,
    /// Filter by the case instance the variable belongs to.
    #[serde(rename = "caseInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_instance_id: Option<Option<String>>,
    /// Only include historic variable instances which belong to one of the passed and  case execution ids.
    #[serde(rename = "caseExecutionIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_execution_id_in: Option<Option<Vec<String>>>,
    /// Only include historic variable instances which belong to one of the passed and  case activity ids.
    #[serde(rename = "caseActivityIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_activity_id_in: Option<Option<Vec<String>>>,
    /// Only include historic variable instances which belong to one of the passed and  task ids.
    #[serde(rename = "taskIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_id_in: Option<Option<Vec<String>>>,
    /// Only include historic variable instances which belong to one of the passed and  activity instance ids.
    #[serde(rename = "activityInstanceIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_instance_id_in: Option<Option<Vec<String>>>,
    /// Only include historic variable instances which belong to one of the passed and comma- separated tenant ids.
    #[serde(rename = "tenantIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id_in: Option<Option<Vec<String>>>,
    /// Only include historic variable instances that belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "withoutTenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub without_tenant_id: Option<Option<bool>>,
    /// Only include historic variable instances which belong to one of the passed  variable names.
    #[serde(rename = "variableNameIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variable_name_in: Option<Option<Vec<String>>>,
    /// An array of criteria to sort the result by. Each element of the array is                      an object that specifies one ordering. The position in the array                      identifies the rank of an ordering, i.e., whether it is primary, secondary,                      etc. Sorting has no effect for `count` endpoints
    #[serde(rename = "sorting", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub sorting: Option<Option<Vec<models::HistoricVariableInstanceQueryDtoSortingInner>>>,
}

impl HistoricVariableInstanceQueryDto {
    /// A Historic Variable Instance instance query which defines a list of Historic Variable Instance instances
    pub fn new() -> HistoricVariableInstanceQueryDto {
        HistoricVariableInstanceQueryDto {
            variable_name: None,
            variable_name_like: None,
            variable_value: None,
            variable_names_ignore_case: None,
            variable_values_ignore_case: None,
            variable_type_in: None,
            include_deleted: None,
            process_instance_id: None,
            process_instance_id_in: None,
            process_definition_id: None,
            process_definition_key: None,
            execution_id_in: None,
            case_instance_id: None,
            case_execution_id_in: None,
            case_activity_id_in: None,
            task_id_in: None,
            activity_instance_id_in: None,
            tenant_id_in: None,
            without_tenant_id: None,
            variable_name_in: None,
            sorting: None,
        }
    }
}

