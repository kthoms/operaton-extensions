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


use reqwest;
use serde::{Deserialize, Serialize, de::Error as _};
use crate::{apis::ResponseContent, models};
use super::{Error, configuration, ContentType};

/// struct for passing parameters to the method [`correlate_message_async_operation`]
#[derive(Clone, Debug, Default)]
pub struct CorrelateMessageAsyncOperationParams {
    pub correlation_message_async_dto: Option<models::CorrelationMessageAsyncDto>
}

/// struct for passing parameters to the method [`delete_async_historic_query_based`]
#[derive(Clone, Debug, Default)]
pub struct DeleteAsyncHistoricQueryBasedParams {
    /// **Unallowed property**: `processInstanceQuery`
    pub delete_process_instances_dto: Option<models::DeleteProcessInstancesDto>
}

/// struct for passing parameters to the method [`delete_process_instance`]
#[derive(Clone, Debug)]
pub struct DeleteProcessInstanceParams {
    /// The id of the process instance to be deleted.
    pub id: String,
    /// If set to true, the custom listeners will be skipped.
    pub skip_custom_listeners: Option<bool>,
    /// If set to true, the input/output mappings will be skipped.
    pub skip_io_mappings: Option<bool>,
    /// If set to true, subprocesses related to deleted processes will be skipped.
    pub skip_subprocesses: Option<bool>,
    /// If set to false, the request will still be successful if the process id is not found.
    pub fail_if_not_exists: Option<bool>
}

impl DeleteProcessInstanceParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, skip_custom_listeners: None, skip_io_mappings: None, skip_subprocesses: None, fail_if_not_exists: None }
    }
}

/// struct for passing parameters to the method [`delete_process_instance_variable`]
#[derive(Clone, Debug)]
pub struct DeleteProcessInstanceVariableParams {
    /// The id of the process instance to delete the variable from.
    pub id: String,
    /// The name of the variable to delete.
    pub var_name: String
}

impl DeleteProcessInstanceVariableParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String, var_name: String) -> Self {
        Self { id, var_name }
    }
}

/// struct for passing parameters to the method [`delete_process_instances_async_operation`]
#[derive(Clone, Debug, Default)]
pub struct DeleteProcessInstancesAsyncOperationParams {
    /// **Unallowed property**: `historicProcessInstanceQuery`
    pub delete_process_instances_dto: Option<models::DeleteProcessInstancesDto>
}

/// struct for passing parameters to the method [`get_activity_instance_tree`]
#[derive(Clone, Debug)]
pub struct GetActivityInstanceTreeParams {
    /// The id of the process instance for which the activity instance should be retrieved.
    pub id: String
}

impl GetActivityInstanceTreeParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_process_instance`]
#[derive(Clone, Debug)]
pub struct GetProcessInstanceParams {
    /// The id of the process instance to be retrieved.
    pub id: String
}

impl GetProcessInstanceParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_process_instance_variable`]
#[derive(Clone, Debug)]
pub struct GetProcessInstanceVariableParams {
    /// The id of the process instance to retrieve the variable for.
    pub id: String,
    /// The name of the variable to retrieve.
    pub var_name: String,
    /// Determines whether serializable variable values (typically variables that store custom Java objects) should be deserialized on server side (default true).  If set to true, a serializable variable will be deserialized on server side and transformed to JSON using [Jackson's](https://github.com/FasterXML/jackson) POJO/bean property introspection feature. Note that this requires the Java classes of the variable value to be on the REST API's classpath.  If set to false, a serializable variable will be returned in its serialized format. For example, a variable that is serialized as XML will be returned as a JSON string containing XML.  Note: While true is the default value for reasons of backward compatibility, we recommend setting this parameter to false when developing web applications that are independent of the Java process applications deployed to the engine.
    pub deserialize_value: Option<bool>
}

impl GetProcessInstanceVariableParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String, var_name: String) -> Self {
        Self { id, var_name, deserialize_value: None }
    }
}

/// struct for passing parameters to the method [`get_process_instance_variable_binary`]
#[derive(Clone, Debug)]
pub struct GetProcessInstanceVariableBinaryParams {
    /// The id of the process instance to retrieve the variable for.
    pub id: String,
    /// The name of the variable to retrieve.
    pub var_name: String
}

impl GetProcessInstanceVariableBinaryParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String, var_name: String) -> Self {
        Self { id, var_name }
    }
}

/// struct for passing parameters to the method [`get_process_instance_variables`]
#[derive(Clone, Debug)]
pub struct GetProcessInstanceVariablesParams {
    /// The id of the process instance to retrieve the variables from.
    pub id: String,
    /// Determines whether serializable variable values (typically variables that store custom Java objects) should be deserialized on server side (default true).  If set to true, a serializable variable will be deserialized on server side and transformed to JSON using [Jackson's](https://github.com/FasterXML/jackson) POJO/bean property introspection feature. Note that this requires the Java classes of the variable value to be on the REST API's classpath.  If set to false, a serializable variable will be returned in its serialized format. For example, a variable that is serialized as XML will be returned as a JSON string containing XML.  Note: While true is the default value for reasons of backward compatibility, we recommend setting this parameter to false when developing web applications that are independent of the Java process applications deployed to the engine.
    pub deserialize_values: Option<bool>
}

impl GetProcessInstanceVariablesParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, deserialize_values: None }
    }
}

/// struct for passing parameters to the method [`get_process_instances`]
#[derive(Clone, Debug, Default)]
pub struct GetProcessInstancesParams {
    /// Sort the results lexicographically by a given criterion. Must be used in conjunction with the sortOrder parameter.
    pub sort_by: Option<String>,
    /// Sort the results in a given order. Values may be asc for ascending order or desc for descending order. Must be used in conjunction with the sortBy parameter.
    pub sort_order: Option<String>,
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>,
    /// Filter by a comma-separated list of process instance ids.
    pub process_instance_ids: Option<String>,
    /// Filter by process instance business key.
    pub business_key: Option<String>,
    /// Filter by process instance business key that the parameter is a substring of.
    pub business_key_like: Option<String>,
    /// Filter by case instance id. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    pub case_instance_id: Option<String>,
    /// Filter by the deployment the id belongs to.
    pub process_definition_id: Option<String>,
    /// Filter by the key of the process definition the instances run on.
    pub process_definition_key: Option<String>,
    /// Filter by a comma-separated list of process definition keys. A process instance must have one of the given process definition keys.
    pub process_definition_key_in: Option<String>,
    /// Exclude instances by a comma-separated list of process definition keys. A process instance must not have one of the given process definition keys.
    pub process_definition_key_not_in: Option<String>,
    /// Filter by the deployment the id belongs to.
    pub deployment_id: Option<String>,
    /// Restrict query to all process instances that are sub process instances of the given process instance. Takes a process instance id.
    pub super_process_instance: Option<String>,
    /// Restrict query to all process instances that have the given process instance as a sub process instance. Takes a process instance id.
    pub sub_process_instance: Option<String>,
    /// Restrict query to all process instances that are sub process instances of the given case instance. Takes a case instance id.
    pub super_case_instance: Option<String>,
    /// Restrict query to all process instances that have the given case instance as a sub case instance. Takes a case instance id.
    pub sub_case_instance: Option<String>,
    /// Only include active process instances. Value may only be true, as false is the default behavior.
    pub active: Option<bool>,
    /// Only include suspended process instances. Value may only be true, as false is the default behavior.
    pub suspended: Option<bool>,
    /// Filter by presence of incidents. Selects only process instances that have an incident.
    pub with_incident: Option<bool>,
    /// Filter by the incident id.
    pub incident_id: Option<String>,
    /// Filter by the incident type. See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/incidents/#incident-types) for a list of incident types.
    pub incident_type: Option<String>,
    /// Filter by the incident message. Exact match.
    pub incident_message: Option<String>,
    /// Filter by the incident message that the parameter is a substring of.
    pub incident_message_like: Option<String>,
    /// Filter by a comma-separated list of tenant ids. A process instance must have one of the given tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include process instances which belong to no tenant.
    pub without_tenant_id: Option<bool>,
    /// Only include process instances which process definition has no tenant id.
    pub process_definition_without_tenant_id: Option<bool>,
    /// Filter by a comma-separated list of activity ids. A process instance must currently wait in a leaf activity with one of the given activity ids.
    pub activity_id_in: Option<String>,
    /// Restrict the query to all process instances that are top level process instances.
    pub root_process_instances: Option<bool>,
    /// Filter by root process instance id.
    pub root_process_instance_id: Option<String>,
    /// Restrict the query to all process instances that are leaf instances. (i.e. don't have any sub instances).
    pub leaf_process_instances: Option<bool>,
    /// Only include process instances that have variables with certain values. Variable filtering expressions are comma-separated and are structured as follows:  A valid parameter value has the form `key_operator_value`. `key` is the variable name, `operator` is the comparison operator to be used and `value` the variable value.  **Note**: Values are always treated as String objects on server side.  Valid `operator` values are: `eq` - equal to; `neq` - not equal to; `gt` - greater than; `gteq` - greater than or equal to; `lt` - lower than; `lteq` - lower than or equal to; `like`. `key` and `value` may not contain underscore or comma characters.
    pub variables: Option<String>,
    /// Match all variable names in this query case-insensitively. If set to true variableName and variablename are treated as equal.
    pub variable_names_ignore_case: Option<bool>,
    /// Match all variable values in this query case-insensitively. If set to true variableValue and variablevalue are treated as equal.
    pub variable_values_ignore_case: Option<bool>
}

/// struct for passing parameters to the method [`get_process_instances_count`]
#[derive(Clone, Debug, Default)]
pub struct GetProcessInstancesCountParams {
    /// Filter by a comma-separated list of process instance ids.
    pub process_instance_ids: Option<String>,
    /// Filter by process instance business key.
    pub business_key: Option<String>,
    /// Filter by process instance business key that the parameter is a substring of.
    pub business_key_like: Option<String>,
    /// Filter by case instance id. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    pub case_instance_id: Option<String>,
    /// Filter by the deployment the id belongs to.
    pub process_definition_id: Option<String>,
    /// Filter by the key of the process definition the instances run on.
    pub process_definition_key: Option<String>,
    /// Filter by a comma-separated list of process definition keys. A process instance must have one of the given process definition keys.
    pub process_definition_key_in: Option<String>,
    /// Exclude instances by a comma-separated list of process definition keys. A process instance must not have one of the given process definition keys.
    pub process_definition_key_not_in: Option<String>,
    /// Filter by the deployment the id belongs to.
    pub deployment_id: Option<String>,
    /// Restrict query to all process instances that are sub process instances of the given process instance. Takes a process instance id.
    pub super_process_instance: Option<String>,
    /// Restrict query to all process instances that have the given process instance as a sub process instance. Takes a process instance id.
    pub sub_process_instance: Option<String>,
    /// Restrict query to all process instances that are sub process instances of the given case instance. Takes a case instance id.
    pub super_case_instance: Option<String>,
    /// Restrict query to all process instances that have the given case instance as a sub case instance. Takes a case instance id.
    pub sub_case_instance: Option<String>,
    /// Only include active process instances. Value may only be true, as false is the default behavior.
    pub active: Option<bool>,
    /// Only include suspended process instances. Value may only be true, as false is the default behavior.
    pub suspended: Option<bool>,
    /// Filter by presence of incidents. Selects only process instances that have an incident.
    pub with_incident: Option<bool>,
    /// Filter by the incident id.
    pub incident_id: Option<String>,
    /// Filter by the incident type. See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/incidents/#incident-types) for a list of incident types.
    pub incident_type: Option<String>,
    /// Filter by the incident message. Exact match.
    pub incident_message: Option<String>,
    /// Filter by the incident message that the parameter is a substring of.
    pub incident_message_like: Option<String>,
    /// Filter by a comma-separated list of tenant ids. A process instance must have one of the given tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include process instances which belong to no tenant.
    pub without_tenant_id: Option<bool>,
    /// Only include process instances which process definition has no tenant id.
    pub process_definition_without_tenant_id: Option<bool>,
    /// Filter by a comma-separated list of activity ids. A process instance must currently wait in a leaf activity with one of the given activity ids.
    pub activity_id_in: Option<String>,
    /// Restrict the query to all process instances that are top level process instances.
    pub root_process_instances: Option<bool>,
    /// Filter by root process instance id.
    pub root_process_instance_id: Option<String>,
    /// Restrict the query to all process instances that are leaf instances. (i.e. don't have any sub instances).
    pub leaf_process_instances: Option<bool>,
    /// Only include process instances that have variables with certain values. Variable filtering expressions are comma-separated and are structured as follows:  A valid parameter value has the form `key_operator_value`. `key` is the variable name, `operator` is the comparison operator to be used and `value` the variable value.  **Note**: Values are always treated as String objects on server side.  Valid `operator` values are: `eq` - equal to; `neq` - not equal to; `gt` - greater than; `gteq` - greater than or equal to; `lt` - lower than; `lteq` - lower than or equal to; `like`. `key` and `value` may not contain underscore or comma characters.
    pub variables: Option<String>,
    /// Match all variable names in this query case-insensitively. If set to true variableName and variablename are treated as equal.
    pub variable_names_ignore_case: Option<bool>,
    /// Match all variable values in this query case-insensitively. If set to true variableValue and variablevalue are treated as equal.
    pub variable_values_ignore_case: Option<bool>
}

/// struct for passing parameters to the method [`modify_process_instance`]
#[derive(Clone, Debug)]
pub struct ModifyProcessInstanceParams {
    /// The id of the process instance to modify.
    pub id: String,
    pub process_instance_modification_dto: Option<models::ProcessInstanceModificationDto>
}

impl ModifyProcessInstanceParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, process_instance_modification_dto: None }
    }
}

/// struct for passing parameters to the method [`modify_process_instance_async_operation`]
#[derive(Clone, Debug)]
pub struct ModifyProcessInstanceAsyncOperationParams {
    /// The id of the process instance to modify.
    pub id: String,
    pub process_instance_modification_dto: Option<models::ProcessInstanceModificationDto>
}

impl ModifyProcessInstanceAsyncOperationParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, process_instance_modification_dto: None }
    }
}

/// struct for passing parameters to the method [`modify_process_instance_variables`]
#[derive(Clone, Debug)]
pub struct ModifyProcessInstanceVariablesParams {
    /// The id of the process instance to set variables for.
    pub id: String,
    pub patch_variables_dto: Option<models::PatchVariablesDto>
}

impl ModifyProcessInstanceVariablesParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, patch_variables_dto: None }
    }
}

/// struct for passing parameters to the method [`query_process_instances`]
#[derive(Clone, Debug, Default)]
pub struct QueryProcessInstancesParams {
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>,
    pub process_instance_query_dto: Option<models::ProcessInstanceQueryDto>
}

/// struct for passing parameters to the method [`query_process_instances_count`]
#[derive(Clone, Debug, Default)]
pub struct QueryProcessInstancesCountParams {
    pub process_instance_query_dto: Option<models::ProcessInstanceQueryDto>
}

/// struct for passing parameters to the method [`set_process_instance_variable`]
#[derive(Clone, Debug)]
pub struct SetProcessInstanceVariableParams {
    /// The id of the process instance to set the variable for.
    pub id: String,
    /// The name of the variable to set.
    pub var_name: String,
    pub variable_value_dto: Option<models::VariableValueDto>
}

impl SetProcessInstanceVariableParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String, var_name: String) -> Self {
        Self { id, var_name, variable_value_dto: None }
    }
}

/// struct for passing parameters to the method [`set_process_instance_variable_binary`]
#[derive(Clone, Debug)]
pub struct SetProcessInstanceVariableBinaryParams {
    /// The id of the process instance to retrieve the variable for.
    pub id: String,
    /// The name of the variable to retrieve.
    pub var_name: String,
    /// The binary data to be set. For File variables, this multipart can contain the filename, binary value and MIME type of the file variable to be set Only the filename is mandatory.
    pub data: Option<crate::upload::Upload>,
    /// The name of the variable type. Either Bytes for a byte array variable or File for a file variable.
    pub value_type: Option<String>
}

impl SetProcessInstanceVariableBinaryParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String, var_name: String) -> Self {
        Self { id, var_name, data: None, value_type: None }
    }
}

/// struct for passing parameters to the method [`set_retries_by_process`]
#[derive(Clone, Debug, Default)]
pub struct SetRetriesByProcessParams {
    /// Please note that if both processInstances and processInstanceQuery are provided, then the resulting execution will be performed on the union of these sets. **Unallowed property**: `historicProcessInstanceQuery`
    pub set_job_retries_by_process_dto: Option<models::SetJobRetriesByProcessDto>
}

/// struct for passing parameters to the method [`set_retries_by_process_historic_query_based`]
#[derive(Clone, Debug, Default)]
pub struct SetRetriesByProcessHistoricQueryBasedParams {
    /// Please note that if both processInstances and historicProcessInstanceQuery are provided, then the resulting execution will be performed on the union of these sets. **Unallowed property**: `processInstanceQuery`
    pub set_job_retries_by_process_dto: Option<models::SetJobRetriesByProcessDto>
}

/// struct for passing parameters to the method [`set_variables_async_operation`]
#[derive(Clone, Debug, Default)]
pub struct SetVariablesAsyncOperationParams {
    pub set_variables_async_dto: Option<models::SetVariablesAsyncDto>
}

/// struct for passing parameters to the method [`update_suspension_state`]
#[derive(Clone, Debug, Default)]
pub struct UpdateSuspensionStateParams {
    pub process_instance_suspension_state_dto: Option<models::ProcessInstanceSuspensionStateDto>
}

/// struct for passing parameters to the method [`update_suspension_state_async_operation`]
#[derive(Clone, Debug, Default)]
pub struct UpdateSuspensionStateAsyncOperationParams {
    pub process_instance_suspension_state_async_dto: Option<models::ProcessInstanceSuspensionStateAsyncDto>
}

/// struct for passing parameters to the method [`update_suspension_state_by_id`]
#[derive(Clone, Debug)]
pub struct UpdateSuspensionStateByIdParams {
    /// The id of the process instance to activate or suspend.
    pub id: String,
    pub suspension_state_dto: Option<models::SuspensionStateDto>
}

impl UpdateSuspensionStateByIdParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, suspension_state_dto: None }
    }
}


/// struct for typed errors of method [`correlate_message_async_operation`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum CorrelateMessageAsyncOperationError {
    Status400(models::ExceptionDto),
    Status403(models::AuthorizationExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`delete_async_historic_query_based`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum DeleteAsyncHistoricQueryBasedError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`delete_process_instance`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum DeleteProcessInstanceError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`delete_process_instance_variable`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum DeleteProcessInstanceVariableError {
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`delete_process_instances_async_operation`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum DeleteProcessInstancesAsyncOperationError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_activity_instance_tree`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetActivityInstanceTreeError {
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_process_instance`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetProcessInstanceError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_process_instance_variable`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetProcessInstanceVariableError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_process_instance_variable_binary`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetProcessInstanceVariableBinaryError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_process_instance_variables`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetProcessInstanceVariablesError {
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_process_instances`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetProcessInstancesError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_process_instances_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetProcessInstancesCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`modify_process_instance`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum ModifyProcessInstanceError {
    Status400(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`modify_process_instance_async_operation`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum ModifyProcessInstanceAsyncOperationError {
    Status400(models::ExceptionDto),
    Status403(models::AuthorizationExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`modify_process_instance_variables`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum ModifyProcessInstanceVariablesError {
    Status400(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_process_instances`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryProcessInstancesError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_process_instances_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryProcessInstancesCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`set_process_instance_variable`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum SetProcessInstanceVariableError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`set_process_instance_variable_binary`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum SetProcessInstanceVariableBinaryError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`set_retries_by_process`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum SetRetriesByProcessError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`set_retries_by_process_historic_query_based`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum SetRetriesByProcessHistoricQueryBasedError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`set_variables_async_operation`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum SetVariablesAsyncOperationError {
    Status400(models::ExceptionDto),
    Status403(models::AuthorizationExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`update_suspension_state`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum UpdateSuspensionStateError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`update_suspension_state_async_operation`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum UpdateSuspensionStateAsyncOperationError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`update_suspension_state_by_id`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum UpdateSuspensionStateByIdError {
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Correlates a message asynchronously to executions that are waiting for this message.  Messages will not be correlated to process definition-level start message events to start process instances.
pub async fn correlate_message_async_operation(configuration: &configuration::Configuration, params: CorrelateMessageAsyncOperationParams) -> Result<models::BatchDto, Error<CorrelateMessageAsyncOperationError>> {

    let uri_str = format!("{}/process-instance/message-async", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.correlation_message_async_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::BatchDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::BatchDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Deletes a set of process instances asynchronously (batch) based on a historic process instance query.
pub async fn delete_async_historic_query_based(configuration: &configuration::Configuration, params: DeleteAsyncHistoricQueryBasedParams) -> Result<models::BatchDto, Error<DeleteAsyncHistoricQueryBasedError>> {

    let uri_str = format!("{}/process-instance/delete-historic-query-based", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.delete_process_instances_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::BatchDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::BatchDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Deletes a running process instance by id.
pub async fn delete_process_instance(configuration: &configuration::Configuration, params: DeleteProcessInstanceParams) -> Result<(), Error<DeleteProcessInstanceError>> {

    let uri_str = format!("{}/process-instance/{id}", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::DELETE, &uri_str);

    if let Some(ref param_value) = params.skip_custom_listeners {
        req_builder = req_builder.query(&[("skipCustomListeners", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.skip_io_mappings {
        req_builder = req_builder.query(&[("skipIoMappings", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.skip_subprocesses {
        req_builder = req_builder.query(&[("skipSubprocesses", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.fail_if_not_exists {
        req_builder = req_builder.query(&[("failIfNotExists", &param_value.to_string())]);
    }
    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Deletes a variable of a process instance by id.
pub async fn delete_process_instance_variable(configuration: &configuration::Configuration, params: DeleteProcessInstanceVariableParams) -> Result<(), Error<DeleteProcessInstanceVariableError>> {

    let uri_str = format!("{}/process-instance/{id}/variables/{varName}", configuration.base_path, id=crate::apis::path_segment(&params.id)?, varName=crate::apis::path_segment(&params.var_name)?);
    let mut req_builder = configuration.client.request(reqwest::Method::DELETE, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Deletes multiple process instances asynchronously (batch).
pub async fn delete_process_instances_async_operation(configuration: &configuration::Configuration, params: DeleteProcessInstancesAsyncOperationParams) -> Result<models::BatchDto, Error<DeleteProcessInstancesAsyncOperationError>> {

    let uri_str = format!("{}/process-instance/delete", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.delete_process_instances_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::BatchDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::BatchDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves an Activity Instance (Tree) for a given process instance by id.
pub async fn get_activity_instance_tree(configuration: &configuration::Configuration, params: GetActivityInstanceTreeParams) -> Result<models::ActivityInstanceDto, Error<GetActivityInstanceTreeError>> {

    let uri_str = format!("{}/process-instance/{id}/activity-instances", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ActivityInstanceDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ActivityInstanceDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves a process instance by id, according to the `ProcessInstance` interface in the engine.
pub async fn get_process_instance(configuration: &configuration::Configuration, params: GetProcessInstanceParams) -> Result<models::ProcessInstanceDto, Error<GetProcessInstanceError>> {

    let uri_str = format!("{}/process-instance/{id}", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ProcessInstanceDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ProcessInstanceDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves a variable of a given process instance by id.
pub async fn get_process_instance_variable(configuration: &configuration::Configuration, params: GetProcessInstanceVariableParams) -> Result<models::VariableValueDto, Error<GetProcessInstanceVariableError>> {

    let uri_str = format!("{}/process-instance/{id}/variables/{varName}", configuration.base_path, id=crate::apis::path_segment(&params.id)?, varName=crate::apis::path_segment(&params.var_name)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.deserialize_value {
        req_builder = req_builder.query(&[("deserializeValue", &param_value.to_string())]);
    }
    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::VariableValueDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::VariableValueDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the content of a Process Variable by the Process Instance id and the Process Variable name. Applicable for byte array or file Process Variables.
pub async fn get_process_instance_variable_binary(configuration: &configuration::Configuration, params: GetProcessInstanceVariableBinaryParams) -> Result<reqwest::Response, Error<GetProcessInstanceVariableBinaryError>> {

    let uri_str = format!("{}/process-instance/{id}/variables/{varName}/data", configuration.base_path, id=crate::apis::path_segment(&params.id)?, varName=crate::apis::path_segment(&params.var_name)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        Ok(resp)
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves all variables of a given process instance by id.
pub async fn get_process_instance_variables(configuration: &configuration::Configuration, params: GetProcessInstanceVariablesParams) -> Result<std::collections::HashMap<String, models::VariableValueDto>, Error<GetProcessInstanceVariablesError>> {

    let uri_str = format!("{}/process-instance/{id}/variables", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.deserialize_values {
        req_builder = req_builder.query(&[("deserializeValues", &param_value.to_string())]);
    }
    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for process instances that fulfill given parameters. Parameters may be static as well as dynamic runtime properties of process instances. The size of the result set can be retrieved by using the Get Instance Count method.
pub async fn get_process_instances(configuration: &configuration::Configuration, params: GetProcessInstancesParams) -> Result<Vec<models::ProcessInstanceDto>, Error<GetProcessInstancesError>> {

    let uri_str = format!("{}/process-instance", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.sort_by {
        req_builder = req_builder.query(&[("sortBy", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.sort_order {
        req_builder = req_builder.query(&[("sortOrder", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.first_result {
        req_builder = req_builder.query(&[("firstResult", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.max_results {
        req_builder = req_builder.query(&[("maxResults", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_ids {
        req_builder = req_builder.query(&[("processInstanceIds", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.business_key {
        req_builder = req_builder.query(&[("businessKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.business_key_like {
        req_builder = req_builder.query(&[("businessKeyLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_instance_id {
        req_builder = req_builder.query(&[("caseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key_in {
        req_builder = req_builder.query(&[("processDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key_not_in {
        req_builder = req_builder.query(&[("processDefinitionKeyNotIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.deployment_id {
        req_builder = req_builder.query(&[("deploymentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.super_process_instance {
        req_builder = req_builder.query(&[("superProcessInstance", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.sub_process_instance {
        req_builder = req_builder.query(&[("subProcessInstance", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.super_case_instance {
        req_builder = req_builder.query(&[("superCaseInstance", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.sub_case_instance {
        req_builder = req_builder.query(&[("subCaseInstance", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.active {
        req_builder = req_builder.query(&[("active", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.suspended {
        req_builder = req_builder.query(&[("suspended", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.with_incident {
        req_builder = req_builder.query(&[("withIncident", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_id {
        req_builder = req_builder.query(&[("incidentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_type {
        req_builder = req_builder.query(&[("incidentType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_message {
        req_builder = req_builder.query(&[("incidentMessage", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_message_like {
        req_builder = req_builder.query(&[("incidentMessageLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_without_tenant_id {
        req_builder = req_builder.query(&[("processDefinitionWithoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_id_in {
        req_builder = req_builder.query(&[("activityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.root_process_instances {
        req_builder = req_builder.query(&[("rootProcessInstances", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.root_process_instance_id {
        req_builder = req_builder.query(&[("rootProcessInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.leaf_process_instances {
        req_builder = req_builder.query(&[("leafProcessInstances", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variables {
        req_builder = req_builder.query(&[("variables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_names_ignore_case {
        req_builder = req_builder.query(&[("variableNamesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_values_ignore_case {
        req_builder = req_builder.query(&[("variableValuesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::ProcessInstanceDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::ProcessInstanceDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for the number of process instances that fulfill given parameters.
pub async fn get_process_instances_count(configuration: &configuration::Configuration, params: GetProcessInstancesCountParams) -> Result<models::CountResultDto, Error<GetProcessInstancesCountError>> {

    let uri_str = format!("{}/process-instance/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.process_instance_ids {
        req_builder = req_builder.query(&[("processInstanceIds", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.business_key {
        req_builder = req_builder.query(&[("businessKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.business_key_like {
        req_builder = req_builder.query(&[("businessKeyLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_instance_id {
        req_builder = req_builder.query(&[("caseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key_in {
        req_builder = req_builder.query(&[("processDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key_not_in {
        req_builder = req_builder.query(&[("processDefinitionKeyNotIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.deployment_id {
        req_builder = req_builder.query(&[("deploymentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.super_process_instance {
        req_builder = req_builder.query(&[("superProcessInstance", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.sub_process_instance {
        req_builder = req_builder.query(&[("subProcessInstance", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.super_case_instance {
        req_builder = req_builder.query(&[("superCaseInstance", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.sub_case_instance {
        req_builder = req_builder.query(&[("subCaseInstance", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.active {
        req_builder = req_builder.query(&[("active", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.suspended {
        req_builder = req_builder.query(&[("suspended", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.with_incident {
        req_builder = req_builder.query(&[("withIncident", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_id {
        req_builder = req_builder.query(&[("incidentId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_type {
        req_builder = req_builder.query(&[("incidentType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_message {
        req_builder = req_builder.query(&[("incidentMessage", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_message_like {
        req_builder = req_builder.query(&[("incidentMessageLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_without_tenant_id {
        req_builder = req_builder.query(&[("processDefinitionWithoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_id_in {
        req_builder = req_builder.query(&[("activityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.root_process_instances {
        req_builder = req_builder.query(&[("rootProcessInstances", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.root_process_instance_id {
        req_builder = req_builder.query(&[("rootProcessInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.leaf_process_instances {
        req_builder = req_builder.query(&[("leafProcessInstances", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variables {
        req_builder = req_builder.query(&[("variables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_names_ignore_case {
        req_builder = req_builder.query(&[("variableNamesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_values_ignore_case {
        req_builder = req_builder.query(&[("variableValuesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::CountResultDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::CountResultDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Submits a list of modification instructions to change a process instance's execution state. A modification instruction is one of the following:  * Starting execution before an activity * Starting execution after an activity on its single outgoing sequence flow * Starting execution on a specific sequence flow * Canceling an activity instance, transition instance, or all instances (activity or transition) for an activity  Instructions are executed immediately and in the order they are provided in this request's body. Variables can be provided with every starting instruction.  The exact semantics of modification can be read about in the [User guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/process-instance-modification/).
pub async fn modify_process_instance(configuration: &configuration::Configuration, params: ModifyProcessInstanceParams) -> Result<(), Error<ModifyProcessInstanceError>> {

    let uri_str = format!("{}/process-instance/{id}/modification", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.process_instance_modification_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Submits a list of modification instructions to change a process instance's execution state async. A modification instruction is one of the following:  * Starting execution before an activity * Starting execution after an activity on its single outgoing sequence flow * Starting execution on a specific sequence flow * Cancelling an activity instance, transition instance, or all instances (activity or transition) for an activity  Instructions are executed asynchronous and in the order they are provided in this request's body. Variables can be provided with every starting instruction.  The exact semantics of modification can be read about in the [User guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/process-instance-modification/).
pub async fn modify_process_instance_async_operation(configuration: &configuration::Configuration, params: ModifyProcessInstanceAsyncOperationParams) -> Result<models::BatchDto, Error<ModifyProcessInstanceAsyncOperationError>> {

    let uri_str = format!("{}/process-instance/{id}/modification-async", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.process_instance_modification_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::BatchDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::BatchDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Updates or deletes the variables of a process instance by id. Updates precede deletions. So, if a variable is updated AND deleted, the deletion overrides the update.
pub async fn modify_process_instance_variables(configuration: &configuration::Configuration, params: ModifyProcessInstanceVariablesParams) -> Result<(), Error<ModifyProcessInstanceVariablesError>> {

    let uri_str = format!("{}/process-instance/{id}/variables", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.patch_variables_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for process instances that fulfill given parameters through a JSON object. This method is slightly more powerful than the Get Instances method because it allows filtering by multiple process variables of types `string`, `number` or `boolean`.
pub async fn query_process_instances(configuration: &configuration::Configuration, params: QueryProcessInstancesParams) -> Result<Vec<models::ProcessInstanceDto>, Error<QueryProcessInstancesError>> {

    let uri_str = format!("{}/process-instance", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref param_value) = params.first_result {
        req_builder = req_builder.query(&[("firstResult", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.max_results {
        req_builder = req_builder.query(&[("maxResults", &param_value.to_string())]);
    }
    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.process_instance_query_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::ProcessInstanceDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::ProcessInstanceDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for the number of process instances that fulfill the given parameters. This method takes the same message body as the Get Instances (POST) method and therefore it is slightly more powerful than the Get Instance Count method.
pub async fn query_process_instances_count(configuration: &configuration::Configuration, params: QueryProcessInstancesCountParams) -> Result<models::CountResultDto, Error<QueryProcessInstancesCountError>> {

    let uri_str = format!("{}/process-instance/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.process_instance_query_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::CountResultDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::CountResultDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Sets a variable of a given process instance by id.
pub async fn set_process_instance_variable(configuration: &configuration::Configuration, params: SetProcessInstanceVariableParams) -> Result<(), Error<SetProcessInstanceVariableError>> {

    let uri_str = format!("{}/process-instance/{id}/variables/{varName}", configuration.base_path, id=crate::apis::path_segment(&params.id)?, varName=crate::apis::path_segment(&params.var_name)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.variable_value_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Sets the serialized value for a binary variable or the binary value for a file variable.
pub async fn set_process_instance_variable_binary(configuration: &configuration::Configuration, params: SetProcessInstanceVariableBinaryParams) -> Result<(), Error<SetProcessInstanceVariableBinaryError>> {

    let uri_str = format!("{}/process-instance/{id}/variables/{varName}/data", configuration.base_path, id=crate::apis::path_segment(&params.id)?, varName=crate::apis::path_segment(&params.var_name)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    let mut multipart_form = reqwest::multipart::Form::new();
    if let Some(param_value) = params.data {
        multipart_form = multipart_form.part("data", param_value.into_part()?);
    }
    if let Some(param_value) = params.value_type {
        multipart_form = multipart_form.text("valueType", param_value.to_string());
    }
    req_builder = req_builder.multipart(multipart_form);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Create a batch to set retries of jobs associated with given processes asynchronously.
pub async fn set_retries_by_process(configuration: &configuration::Configuration, params: SetRetriesByProcessParams) -> Result<models::BatchDto, Error<SetRetriesByProcessError>> {

    let uri_str = format!("{}/process-instance/job-retries", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.set_job_retries_by_process_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::BatchDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::BatchDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Create a batch to set retries of jobs asynchronously based on a historic process instance query.
pub async fn set_retries_by_process_historic_query_based(configuration: &configuration::Configuration, params: SetRetriesByProcessHistoricQueryBasedParams) -> Result<models::BatchDto, Error<SetRetriesByProcessHistoricQueryBasedError>> {

    let uri_str = format!("{}/process-instance/job-retries-historic-query-based", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.set_job_retries_by_process_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::BatchDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::BatchDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Update or create runtime process variables in the root scope of process instances.
pub async fn set_variables_async_operation(configuration: &configuration::Configuration, params: SetVariablesAsyncOperationParams) -> Result<models::BatchDto, Error<SetVariablesAsyncOperationError>> {

    let uri_str = format!("{}/process-instance/variables-async", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.set_variables_async_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::BatchDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::BatchDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Activates or suspends process instances by providing certain criteria:  # Activate/Suspend Process Instance By Process Definition Id * `suspend` * `processDefinitionId`  # Activate/Suspend Process Instance By Process Definition Key  * `suspend` * `processDefinitionKey` * `processDefinitionTenantId` * `processDefinitionWithoutTenantId`  # Activate/Suspend Process Instance In Group * `suspend` * `processInstanceIds` * `processInstanceQuery` * `historicProcessInstanceQuery`
pub async fn update_suspension_state(configuration: &configuration::Configuration, params: UpdateSuspensionStateParams) -> Result<(), Error<UpdateSuspensionStateError>> {

    let uri_str = format!("{}/process-instance/suspended", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.process_instance_suspension_state_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Activates or suspends process instances asynchronously with a list of process instance ids, a process instance query, and/or a historical process instance query.
pub async fn update_suspension_state_async_operation(configuration: &configuration::Configuration, params: UpdateSuspensionStateAsyncOperationParams) -> Result<models::BatchDto, Error<UpdateSuspensionStateAsyncOperationError>> {

    let uri_str = format!("{}/process-instance/suspended-async", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.process_instance_suspension_state_async_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::BatchDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::BatchDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Activates or suspends a given process instance by id.
pub async fn update_suspension_state_by_id(configuration: &configuration::Configuration, params: UpdateSuspensionStateByIdParams) -> Result<(), Error<UpdateSuspensionStateByIdError>> {

    let uri_str = format!("{}/process-instance/{id}/suspended", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.suspension_state_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        Err(crate::http::error_response(resp).await)
    }
}


impl crate::error::ErrorEntity for CorrelateMessageAsyncOperationError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            403 => crate::http::parse_model(body).ok().map(Self::Status403),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for DeleteAsyncHistoricQueryBasedError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for DeleteProcessInstanceError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for DeleteProcessInstanceVariableError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for DeleteProcessInstancesAsyncOperationError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetActivityInstanceTreeError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetProcessInstanceError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetProcessInstanceVariableError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetProcessInstanceVariableBinaryError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetProcessInstanceVariablesError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetProcessInstancesError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetProcessInstancesCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for ModifyProcessInstanceError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for ModifyProcessInstanceAsyncOperationError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            403 => crate::http::parse_model(body).ok().map(Self::Status403),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for ModifyProcessInstanceVariablesError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for QueryProcessInstancesError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for QueryProcessInstancesCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for SetProcessInstanceVariableError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for SetProcessInstanceVariableBinaryError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for SetRetriesByProcessError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for SetRetriesByProcessHistoricQueryBasedError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for SetVariablesAsyncOperationError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            403 => crate::http::parse_model(body).ok().map(Self::Status403),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for UpdateSuspensionStateError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for UpdateSuspensionStateAsyncOperationError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for UpdateSuspensionStateByIdError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}
