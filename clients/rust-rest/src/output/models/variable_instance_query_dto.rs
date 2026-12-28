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

/// VariableInstanceQueryDto : A variable instance query which defines a list of variable instances
#[derive(Clone, Default, Debug, PartialEq, Serialize, Deserialize)]
pub struct VariableInstanceQueryDto {
    /// Filter by variable instance name.
    #[serde(rename = "variableName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variable_name: Option<Option<String>>,
    /// Filter by the variable instance name. The parameter can include the wildcard `%` to express like-strategy such as: starts with (`%`name), ends with (name`%`) or contains (`%`name`%`).
    #[serde(rename = "variableNameLike", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variable_name_like: Option<Option<String>>,
    /// Only include variable instances which belong to one of the passed  process instance ids.
    #[serde(rename = "processInstanceIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id_in: Option<Option<Vec<String>>>,
    /// Only include variable instances which belong to one of the passed  execution ids.
    #[serde(rename = "executionIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub execution_id_in: Option<Option<Vec<String>>>,
    /// Only include variable instances which belong to one of the passed  case instance ids.
    #[serde(rename = "caseInstanceIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_instance_id_in: Option<Option<Vec<String>>>,
    /// Only include variable instances which belong to one of the passed  case execution ids.
    #[serde(rename = "caseExecutionIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_execution_id_in: Option<Option<Vec<String>>>,
    /// Only include variable instances which belong to one of the passed  task ids.
    #[serde(rename = "taskIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_id_in: Option<Option<Vec<String>>>,
    /// Only include variable instances which belong to one of the passed  batch ids.
    #[serde(rename = "batchIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub batch_id_in: Option<Option<Vec<String>>>,
    /// Only include variable instances which belong to one of the passed  activity instance ids.
    #[serde(rename = "activityInstanceIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_instance_id_in: Option<Option<Vec<String>>>,
    /// Only include variable instances which belong to one of the passed  tenant ids.
    #[serde(rename = "tenantIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id_in: Option<Option<Vec<String>>>,
    /// An array to only include variable instances that have the certain values. The array consists of objects with the three properties `name`, `operator` and `value`. `name (String)` is the variable name, `operator (String)` is the comparison operator to be used and `value` the variable value. `value` may be `String`, `Number` or `Boolean`.  Valid operator values are: `eq` - equal to; `neq` - not equal to; `gt` - greater than; `gteq` - greater than or equal to; `lt` - lower than; `lteq` - lower than or equal to; `like`
    #[serde(rename = "variableValues", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variable_values: Option<Option<Vec<models::VariableQueryParameterDto>>>,
    /// Match all variable names provided in `variableValues` case-insensitively. If set to `true` **variableName** and **variablename** are treated as equal.
    #[serde(rename = "variableNamesIgnoreCase", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variable_names_ignore_case: Option<Option<bool>>,
    /// Match all variable values provided in `variableValues` case-insensitively. If set to `true` **variableValue** and **variablevalue** are treated as equal.
    #[serde(rename = "variableValuesIgnoreCase", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variable_values_ignore_case: Option<Option<bool>>,
    /// Only include variable instances which belong to one of passed scope ids.
    #[serde(rename = "variableScopeIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variable_scope_id_in: Option<Option<Vec<String>>>,
    /// An array of criteria to sort the result by. Each element of the array is an object that specifies one ordering.                       The position in the array identifies the rank of an ordering, i.e., whether it is primary, secondary, etc.                       Sorting has no effect for `count` endpoints
    #[serde(rename = "sorting", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub sorting: Option<Option<Vec<models::VariableInstanceQueryDtoSortingInner>>>,
}

impl VariableInstanceQueryDto {
    /// A variable instance query which defines a list of variable instances
    pub fn new() -> VariableInstanceQueryDto {
        VariableInstanceQueryDto {
            variable_name: None,
            variable_name_like: None,
            process_instance_id_in: None,
            execution_id_in: None,
            case_instance_id_in: None,
            case_execution_id_in: None,
            task_id_in: None,
            batch_id_in: None,
            activity_instance_id_in: None,
            tenant_id_in: None,
            variable_values: None,
            variable_names_ignore_case: None,
            variable_values_ignore_case: None,
            variable_scope_id_in: None,
            sorting: None,
        }
    }
}

