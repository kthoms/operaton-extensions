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

/// struct for passing parameters to the method [`delete_historic_process_instance`]
#[derive(Clone, Debug)]
pub struct DeleteHistoricProcessInstanceParams {
    /// The id of the historic process instance to be deleted.
    pub id: String,
    /// If set to `false`, the request will still be successful if the process id is not found.
    pub fail_if_not_exists: Option<bool>
}

impl DeleteHistoricProcessInstanceParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, fail_if_not_exists: None }
    }
}

/// struct for passing parameters to the method [`delete_historic_process_instances_async`]
#[derive(Clone, Debug, Default)]
pub struct DeleteHistoricProcessInstancesAsyncParams {
    pub delete_historic_process_instances_dto: Option<models::DeleteHistoricProcessInstancesDto>
}

/// struct for passing parameters to the method [`delete_historic_variable_instances_of_historic_process_instance`]
#[derive(Clone, Debug)]
pub struct DeleteHistoricVariableInstancesOfHistoricProcessInstanceParams {
    /// The id of the process instance for which all historic variables are to be deleted.
    pub id: String
}

impl DeleteHistoricVariableInstancesOfHistoricProcessInstanceParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_historic_process_instance`]
#[derive(Clone, Debug)]
pub struct GetHistoricProcessInstanceParams {
    /// The id of the historic process instance to be retrieved.
    pub id: String
}

impl GetHistoricProcessInstanceParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_historic_process_instance_duration_report`]
#[derive(Clone, Debug)]
pub struct GetHistoricProcessInstanceDurationReportParams {
    /// **Mandatory.** Specifies the type of the report to retrieve. To retrieve a report about the duration of process instances, the value must be set to `duration`.
    pub report_type: String,
    /// **Mandatory.** Specifies the granularity of the report. Valid values are `month` and `quarter`.
    pub period_unit: String,
    /// Filter by process definition ids. Must be a comma-separated list of process definition ids.
    pub process_definition_id_in: Option<String>,
    /// Filter by process definition keys. Must be a comma-separated list of process definition keys.
    pub process_definition_key_in: Option<String>,
    /// Restrict to instances that were started before the given date. By [default](), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2016-01-23T14:42:45.000+0200`.
    pub started_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to instances that were started after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2016-01-23T14:42:45.000+0200`.
    pub started_after: Option<chrono::DateTime<chrono::FixedOffset>>
}

impl GetHistoricProcessInstanceDurationReportParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(report_type: String, period_unit: String) -> Self {
        Self { report_type, period_unit, process_definition_id_in: None, process_definition_key_in: None, started_before: None, started_after: None }
    }
}

/// struct for passing parameters to the method [`get_historic_process_instances`]
#[derive(Clone, Debug, Default)]
pub struct GetHistoricProcessInstancesParams {
    /// Sort the results lexicographically by a given criterion. Must be used in conjunction with the sortOrder parameter.
    pub sort_by: Option<String>,
    /// Sort the results in a given order. Values may be asc for ascending order or desc for descending order. Must be used in conjunction with the sortBy parameter.
    pub sort_order: Option<String>,
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>,
    /// Filter by process instance id.
    pub process_instance_id: Option<String>,
    /// Filter by process instance ids. Filter by a comma-separated list of `Strings`.
    pub process_instance_ids: Option<String>,
    /// Exclude instances by process instance ids. Filter by a comma-separated list of `Strings`.
    pub process_instance_id_not_in: Option<String>,
    /// Filter by the process definition the instances run on.
    pub process_definition_id: Option<String>,
    /// Filter by the key of the process definition the instances run on.
    pub process_definition_key: Option<String>,
    /// Filter by a list of process definition keys. A process instance must have one of the given process definition keys. Filter by a comma-separated list of `Strings`.
    pub process_definition_key_in: Option<String>,
    /// Filter by the name of the process definition the instances run on.
    pub process_definition_name: Option<String>,
    /// Filter by process definition names that the parameter is a substring of.
    pub process_definition_name_like: Option<String>,
    /// Exclude instances that belong to a set of process definitions. Filter by a comma-separated list of `Strings`.
    pub process_definition_key_not_in: Option<String>,
    /// Filter by process instance business key.
    pub process_instance_business_key: Option<String>,
    /// Filter by a list of business keys. A process instance must have one of the given business keys. Filter by a comma-separated list of `Strings`
    pub process_instance_business_key_in: Option<String>,
    /// Filter by process instance business key that the parameter is a substring of.
    pub process_instance_business_key_like: Option<String>,
    /// Restrict the query to all process instances that are top level process instances.
    pub root_process_instances: Option<bool>,
    /// Filter by root process instance id.
    pub root_process_instance_id: Option<String>,
    /// Only include finished process instances. This flag includes all process instances that are completed or terminated. Value may only be `true`, as `false` is the default behavior.
    pub finished: Option<bool>,
    /// Only include unfinished process instances. Value may only be `true`, as `false` is the default behavior.
    pub unfinished: Option<bool>,
    /// Only include process instances which are associated with jobs that have encountered exceptions and still have retries left. Value may only be `true`, as `false` is the default behavior.
    pub with_jobs_retrying: Option<bool>,
    /// Only include process instances which have an incident. Value may only be `true`, as `false` is the default behavior.
    pub with_incidents: Option<bool>,
    /// Only include process instances which have a root incident. Value may only be `true`, as `false` is the default behavior.
    pub with_root_incidents: Option<bool>,
    /// Restrict to instances that have an incident with one of the given ids. Filter by a comma-separated list of `Strings`
    pub incident_id_in: Option<String>,
    /// Filter by the incident type. See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/incidents/#incident-types) for a list of incident types.
    pub incident_type: Option<String>,
    /// Only include process instances which have an incident in status either open or resolved. To get all process instances, use the query parameter withIncidents.
    pub incident_status: Option<String>,
    /// Filter by the incident message. Exact match.
    pub incident_message: Option<String>,
    /// Filter by the incident message that the parameter is a substring of.
    pub incident_message_like: Option<String>,
    /// Restrict to instances that were started before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub started_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to instances that were started after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub started_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to instances that were finished before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub finished_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to instances that were finished after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub finished_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to instances that executed an activity after the given date (inclusive). By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub executed_activity_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to instances that executed an activity before the given date (inclusive). By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub executed_activity_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to instances that executed an job after the given date (inclusive). By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub executed_job_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to instances that executed an job before the given date (inclusive). By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub executed_job_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Only include process instances that were started by the given user.
    pub started_by: Option<String>,
    /// Restrict query to all process instances that are sub process instances of the given process instance. Takes a process instance id.
    pub super_process_instance_id: Option<String>,
    /// Restrict query to one process instance that has a sub process instance with the given id.
    pub sub_process_instance_id: Option<String>,
    /// Restrict query to all process instances that are sub process instances of the given case instance. Takes a case instance id.
    pub super_case_instance_id: Option<String>,
    /// Restrict query to one process instance that has a sub case instance with the given id.
    pub sub_case_instance_id: Option<String>,
    /// Restrict query to all process instances that are sub process instances of the given case instance. Takes a case instance id.
    pub case_instance_id: Option<String>,
    /// Filter by a list of tenant ids. A process instance must have one of the given tenant ids. Filter by a comma-separated list of `Strings`
    pub tenant_id_in: Option<String>,
    /// Only include historic process instances which belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    pub without_tenant_id: Option<bool>,
    /// Restrict to instances with an active activity with one of the given ids. In contrast to the `activeActivityIdIn` filter, it can query for async and incident activities. Filter by a comma-separated list of `Strings`
    pub activity_id_in: Option<String>,
    /// Restrict to instances that executed an activity with one of given ids. Filter by a comma-separated list of `Strings`
    pub executed_activity_id_in: Option<String>,
    /// Restrict to instances that have an active activity with one of given ids. Filter by a comma-separated list of `Strings`
    pub active_activity_id_in: Option<String>,
    /// Restrict to instances that are active.
    pub active: Option<bool>,
    /// Restrict to instances that are suspended.
    pub suspended: Option<bool>,
    /// Restrict to instances that are completed.
    pub completed: Option<bool>,
    /// Restrict to instances that are externallyTerminated.
    pub externally_terminated: Option<bool>,
    /// Restrict to instances that are internallyTerminated.
    pub internally_terminated: Option<bool>,
    /// Only include process instances that have/had variables with certain values. Variable filtering expressions are comma-separated and are structured as follows: A valid parameter value has the form `key_operator_value`. `key` is the variable name, `operator` is the comparison operator to be used and `value` the variable value.  **Note:** Values are always treated as String objects on server side.  Valid operator values are: `eq` - equal to; `neq` - not equal to; `gt` - greater than; `gteq` - greater than or equal to; `lt` - lower than; `lteq` - lower than or equal to; `like`.  Key and value may not contain underscore or comma characters. 
    pub variables: Option<String>,
    /// Match all variable names provided in variables case-insensitively. If set to `true` variableName and variablename are treated as equal.
    pub variable_names_ignore_case: Option<bool>,
    /// Match all variable values provided in variables case-insensitively. If set to `true` variableValue and variablevalue are treated as equal.
    pub variable_values_ignore_case: Option<bool>
}

/// struct for passing parameters to the method [`get_historic_process_instances_count`]
#[derive(Clone, Debug, Default)]
pub struct GetHistoricProcessInstancesCountParams {
    /// Filter by process instance id.
    pub process_instance_id: Option<String>,
    /// Filter by process instance ids. Filter by a comma-separated list of `Strings`.
    pub process_instance_ids: Option<String>,
    /// Exclude instances by process instance ids. Filter by a comma-separated list of `Strings`.
    pub process_instance_id_not_in: Option<String>,
    /// Filter by the process definition the instances run on.
    pub process_definition_id: Option<String>,
    /// Filter by the key of the process definition the instances run on.
    pub process_definition_key: Option<String>,
    /// Filter by a list of process definition keys. A process instance must have one of the given process definition keys. Filter by a comma-separated list of `Strings`.
    pub process_definition_key_in: Option<String>,
    /// Filter by the name of the process definition the instances run on.
    pub process_definition_name: Option<String>,
    /// Filter by process definition names that the parameter is a substring of.
    pub process_definition_name_like: Option<String>,
    /// Exclude instances that belong to a set of process definitions. Filter by a comma-separated list of `Strings`.
    pub process_definition_key_not_in: Option<String>,
    /// Filter by process instance business key.
    pub process_instance_business_key: Option<String>,
    /// Filter by a list of business keys. A process instance must have one of the given business keys. Filter by a comma-separated list of `Strings`
    pub process_instance_business_key_in: Option<String>,
    /// Filter by process instance business key that the parameter is a substring of.
    pub process_instance_business_key_like: Option<String>,
    /// Restrict the query to all process instances that are top level process instances.
    pub root_process_instances: Option<bool>,
    /// Filter by root process instance id.
    pub root_process_instance_id: Option<String>,
    /// Only include finished process instances. This flag includes all process instances that are completed or terminated. Value may only be `true`, as `false` is the default behavior.
    pub finished: Option<bool>,
    /// Only include unfinished process instances. Value may only be `true`, as `false` is the default behavior.
    pub unfinished: Option<bool>,
    /// Only include process instances which are associated with jobs that have encountered exceptions and still have retries left. Value may only be `true`, as `false` is the default behavior.
    pub with_jobs_retrying: Option<bool>,
    /// Only include process instances which have an incident. Value may only be `true`, as `false` is the default behavior.
    pub with_incidents: Option<bool>,
    /// Only include process instances which have a root incident. Value may only be `true`, as `false` is the default behavior.
    pub with_root_incidents: Option<bool>,
    /// Restrict to instances that have an incident with one of the given ids. Filter by a comma-separated list of `Strings`
    pub incident_id_in: Option<String>,
    /// Filter by the incident type. See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/incidents/#incident-types) for a list of incident types.
    pub incident_type: Option<String>,
    /// Only include process instances which have an incident in status either open or resolved. To get all process instances, use the query parameter withIncidents.
    pub incident_status: Option<String>,
    /// Filter by the incident message. Exact match.
    pub incident_message: Option<String>,
    /// Filter by the incident message that the parameter is a substring of.
    pub incident_message_like: Option<String>,
    /// Restrict to instances that were started before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub started_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to instances that were started after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub started_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to instances that were finished before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub finished_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to instances that were finished after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub finished_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to instances that executed an activity after the given date (inclusive). By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub executed_activity_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to instances that executed an activity before the given date (inclusive). By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub executed_activity_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to instances that executed an job after the given date (inclusive). By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub executed_job_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to instances that executed an job before the given date (inclusive). By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub executed_job_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Only include process instances that were started by the given user.
    pub started_by: Option<String>,
    /// Restrict query to all process instances that are sub process instances of the given process instance. Takes a process instance id.
    pub super_process_instance_id: Option<String>,
    /// Restrict query to one process instance that has a sub process instance with the given id.
    pub sub_process_instance_id: Option<String>,
    /// Restrict query to all process instances that are sub process instances of the given case instance. Takes a case instance id.
    pub super_case_instance_id: Option<String>,
    /// Restrict query to one process instance that has a sub case instance with the given id.
    pub sub_case_instance_id: Option<String>,
    /// Restrict query to all process instances that are sub process instances of the given case instance. Takes a case instance id.
    pub case_instance_id: Option<String>,
    /// Filter by a list of tenant ids. A process instance must have one of the given tenant ids. Filter by a comma-separated list of `Strings`
    pub tenant_id_in: Option<String>,
    /// Only include historic process instances which belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    pub without_tenant_id: Option<bool>,
    /// Restrict to instances with an active activity with one of the given ids. In contrast to the `activeActivityIdIn` filter, it can query for async and incident activities. Filter by a comma-separated list of `Strings`
    pub activity_id_in: Option<String>,
    /// Restrict to instances that executed an activity with one of given ids. Filter by a comma-separated list of `Strings`
    pub executed_activity_id_in: Option<String>,
    /// Restrict to instances that have an active activity with one of given ids. Filter by a comma-separated list of `Strings`
    pub active_activity_id_in: Option<String>,
    /// Restrict to instances that are active.
    pub active: Option<bool>,
    /// Restrict to instances that are suspended.
    pub suspended: Option<bool>,
    /// Restrict to instances that are completed.
    pub completed: Option<bool>,
    /// Restrict to instances that are externallyTerminated.
    pub externally_terminated: Option<bool>,
    /// Restrict to instances that are internallyTerminated.
    pub internally_terminated: Option<bool>,
    /// Only include process instances that have/had variables with certain values. Variable filtering expressions are comma-separated and are structured as follows: A valid parameter value has the form `key_operator_value`. `key` is the variable name, `operator` is the comparison operator to be used and `value` the variable value.  **Note:** Values are always treated as String objects on server side.  Valid operator values are: `eq` - equal to; `neq` - not equal to; `gt` - greater than; `gteq` - greater than or equal to; `lt` - lower than; `lteq` - lower than or equal to; `like`.  Key and value may not contain underscore or comma characters. 
    pub variables: Option<String>,
    /// Match all variable names provided in variables case-insensitively. If set to `true` variableName and variablename are treated as equal.
    pub variable_names_ignore_case: Option<bool>,
    /// Match all variable values provided in variables case-insensitively. If set to `true` variableValue and variablevalue are treated as equal.
    pub variable_values_ignore_case: Option<bool>
}

/// struct for passing parameters to the method [`query_historic_process_instances`]
#[derive(Clone, Debug, Default)]
pub struct QueryHistoricProcessInstancesParams {
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>,
    pub historic_process_instance_query_dto: Option<models::HistoricProcessInstanceQueryDto>
}

/// struct for passing parameters to the method [`query_historic_process_instances_count`]
#[derive(Clone, Debug, Default)]
pub struct QueryHistoricProcessInstancesCountParams {
    pub historic_process_instance_query_dto: Option<models::HistoricProcessInstanceQueryDto>
}

/// struct for passing parameters to the method [`set_removal_time_async`]
#[derive(Clone, Debug, Default)]
pub struct SetRemovalTimeAsyncParams {
    pub set_removal_time_to_historic_process_instances_dto: Option<models::SetRemovalTimeToHistoricProcessInstancesDto>
}


/// struct for typed errors of method [`delete_historic_process_instance`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum DeleteHistoricProcessInstanceError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`delete_historic_process_instances_async`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum DeleteHistoricProcessInstancesAsyncError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`delete_historic_variable_instances_of_historic_process_instance`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum DeleteHistoricVariableInstancesOfHistoricProcessInstanceError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_process_instance`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricProcessInstanceError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_process_instance_duration_report`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricProcessInstanceDurationReportError {
    Status400(models::ExceptionDto),
    Status403(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_process_instances`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricProcessInstancesError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_process_instances_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricProcessInstancesCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_historic_process_instances`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryHistoricProcessInstancesError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_historic_process_instances_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryHistoricProcessInstancesCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`set_removal_time_async`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum SetRemovalTimeAsyncError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Deletes a process instance from the history by id.
pub async fn delete_historic_process_instance(configuration: &configuration::Configuration, params: DeleteHistoricProcessInstanceParams) -> Result<(), Error<DeleteHistoricProcessInstanceError>> {

    let uri_str = format!("{}/history/process-instance/{id}", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::DELETE, &uri_str);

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

/// Delete multiple historic process instances asynchronously (batch). At least `historicProcessInstanceIds` or `historicProcessInstanceQuery` has to be provided. If both are provided then all instances matching query criterion and instances from the list will be deleted.
pub async fn delete_historic_process_instances_async(configuration: &configuration::Configuration, params: DeleteHistoricProcessInstancesAsyncParams) -> Result<models::BatchDto, Error<DeleteHistoricProcessInstancesAsyncError>> {

    let uri_str = format!("{}/history/process-instance/delete", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.delete_historic_process_instances_dto);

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

/// Deletes all variables of a process instance from the history by id.
pub async fn delete_historic_variable_instances_of_historic_process_instance(configuration: &configuration::Configuration, params: DeleteHistoricVariableInstancesOfHistoricProcessInstanceParams) -> Result<(), Error<DeleteHistoricVariableInstancesOfHistoricProcessInstanceError>> {

    let uri_str = format!("{}/history/process-instance/{id}/variable-instances", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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

/// Retrieves a historic process instance by id, according to the `HistoricProcessInstance` interface in the engine.
pub async fn get_historic_process_instance(configuration: &configuration::Configuration, params: GetHistoricProcessInstanceParams) -> Result<models::HistoricProcessInstanceDto, Error<GetHistoricProcessInstanceError>> {

    let uri_str = format!("{}/history/process-instance/{id}", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::HistoricProcessInstanceDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::HistoricProcessInstanceDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves a report about the duration of completed process instances, grouped by a period. These reports include the maximum, minimum and average duration of all completed process instances which were started in a given period.  **Note:** This only includes historic data.
pub async fn get_historic_process_instance_duration_report(configuration: &configuration::Configuration, params: GetHistoricProcessInstanceDurationReportParams) -> Result<Vec<models::DurationReportResultDto>, Error<GetHistoricProcessInstanceDurationReportError>> {

    let uri_str = format!("{}/history/process-instance/report", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    req_builder = req_builder.query(&[("reportType", &crate::apis::required_query("reportType", params.report_type.to_string())?)]);
    req_builder = req_builder.query(&[("periodUnit", &crate::apis::required_query("periodUnit", params.period_unit.to_string())?)]);
    if let Some(ref param_value) = params.process_definition_id_in {
        req_builder = req_builder.query(&[("processDefinitionIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key_in {
        req_builder = req_builder.query(&[("processDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.started_before {
        req_builder = req_builder.query(&[("startedBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.started_after {
        req_builder = req_builder.query(&[("startedAfter", &crate::dates::format_date(param_value)?)]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::DurationReportResultDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::DurationReportResultDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for historic process instances that fulfill the given parameters. The size of the result set can be retrieved by using the [Get Process Instance Count](#tag/Historic-Process-Instance/operation/getHistoricProcessInstancesCount) method.
pub async fn get_historic_process_instances(configuration: &configuration::Configuration, params: GetHistoricProcessInstancesParams) -> Result<Vec<models::HistoricProcessInstanceDto>, Error<GetHistoricProcessInstancesError>> {

    let uri_str = format!("{}/history/process-instance", configuration.base_path);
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
    if let Some(ref param_value) = params.process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_ids {
        req_builder = req_builder.query(&[("processInstanceIds", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id_not_in {
        req_builder = req_builder.query(&[("processInstanceIdNotIn", &param_value.to_string())]);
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
    if let Some(ref param_value) = params.process_definition_name {
        req_builder = req_builder.query(&[("processDefinitionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_name_like {
        req_builder = req_builder.query(&[("processDefinitionNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key_not_in {
        req_builder = req_builder.query(&[("processDefinitionKeyNotIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_business_key {
        req_builder = req_builder.query(&[("processInstanceBusinessKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_business_key_in {
        req_builder = req_builder.query(&[("processInstanceBusinessKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_business_key_like {
        req_builder = req_builder.query(&[("processInstanceBusinessKeyLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.root_process_instances {
        req_builder = req_builder.query(&[("rootProcessInstances", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.root_process_instance_id {
        req_builder = req_builder.query(&[("rootProcessInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.finished {
        req_builder = req_builder.query(&[("finished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.unfinished {
        req_builder = req_builder.query(&[("unfinished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.with_jobs_retrying {
        req_builder = req_builder.query(&[("withJobsRetrying", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.with_incidents {
        req_builder = req_builder.query(&[("withIncidents", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.with_root_incidents {
        req_builder = req_builder.query(&[("withRootIncidents", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_id_in {
        req_builder = req_builder.query(&[("incidentIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_type {
        req_builder = req_builder.query(&[("incidentType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_status {
        req_builder = req_builder.query(&[("incidentStatus", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_message {
        req_builder = req_builder.query(&[("incidentMessage", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_message_like {
        req_builder = req_builder.query(&[("incidentMessageLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.started_before {
        req_builder = req_builder.query(&[("startedBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.started_after {
        req_builder = req_builder.query(&[("startedAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.finished_before {
        req_builder = req_builder.query(&[("finishedBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.finished_after {
        req_builder = req_builder.query(&[("finishedAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.executed_activity_after {
        req_builder = req_builder.query(&[("executedActivityAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.executed_activity_before {
        req_builder = req_builder.query(&[("executedActivityBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.executed_job_after {
        req_builder = req_builder.query(&[("executedJobAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.executed_job_before {
        req_builder = req_builder.query(&[("executedJobBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.started_by {
        req_builder = req_builder.query(&[("startedBy", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.super_process_instance_id {
        req_builder = req_builder.query(&[("superProcessInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.sub_process_instance_id {
        req_builder = req_builder.query(&[("subProcessInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.super_case_instance_id {
        req_builder = req_builder.query(&[("superCaseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.sub_case_instance_id {
        req_builder = req_builder.query(&[("subCaseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_instance_id {
        req_builder = req_builder.query(&[("caseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_id_in {
        req_builder = req_builder.query(&[("activityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.executed_activity_id_in {
        req_builder = req_builder.query(&[("executedActivityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.active_activity_id_in {
        req_builder = req_builder.query(&[("activeActivityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.active {
        req_builder = req_builder.query(&[("active", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.suspended {
        req_builder = req_builder.query(&[("suspended", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.completed {
        req_builder = req_builder.query(&[("completed", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.externally_terminated {
        req_builder = req_builder.query(&[("externallyTerminated", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.internally_terminated {
        req_builder = req_builder.query(&[("internallyTerminated", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricProcessInstanceDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricProcessInstanceDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for the number of historic process instances that fulfill the given parameters. Takes the same parameters as the [Get Process Instances](#tag/Historic-Process-Instance/operation/getHistoricProcessInstances) method.
pub async fn get_historic_process_instances_count(configuration: &configuration::Configuration, params: GetHistoricProcessInstancesCountParams) -> Result<models::CountResultDto, Error<GetHistoricProcessInstancesCountError>> {

    let uri_str = format!("{}/history/process-instance/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_ids {
        req_builder = req_builder.query(&[("processInstanceIds", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id_not_in {
        req_builder = req_builder.query(&[("processInstanceIdNotIn", &param_value.to_string())]);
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
    if let Some(ref param_value) = params.process_definition_name {
        req_builder = req_builder.query(&[("processDefinitionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_name_like {
        req_builder = req_builder.query(&[("processDefinitionNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key_not_in {
        req_builder = req_builder.query(&[("processDefinitionKeyNotIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_business_key {
        req_builder = req_builder.query(&[("processInstanceBusinessKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_business_key_in {
        req_builder = req_builder.query(&[("processInstanceBusinessKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_business_key_like {
        req_builder = req_builder.query(&[("processInstanceBusinessKeyLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.root_process_instances {
        req_builder = req_builder.query(&[("rootProcessInstances", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.root_process_instance_id {
        req_builder = req_builder.query(&[("rootProcessInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.finished {
        req_builder = req_builder.query(&[("finished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.unfinished {
        req_builder = req_builder.query(&[("unfinished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.with_jobs_retrying {
        req_builder = req_builder.query(&[("withJobsRetrying", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.with_incidents {
        req_builder = req_builder.query(&[("withIncidents", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.with_root_incidents {
        req_builder = req_builder.query(&[("withRootIncidents", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_id_in {
        req_builder = req_builder.query(&[("incidentIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_type {
        req_builder = req_builder.query(&[("incidentType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_status {
        req_builder = req_builder.query(&[("incidentStatus", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_message {
        req_builder = req_builder.query(&[("incidentMessage", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.incident_message_like {
        req_builder = req_builder.query(&[("incidentMessageLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.started_before {
        req_builder = req_builder.query(&[("startedBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.started_after {
        req_builder = req_builder.query(&[("startedAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.finished_before {
        req_builder = req_builder.query(&[("finishedBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.finished_after {
        req_builder = req_builder.query(&[("finishedAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.executed_activity_after {
        req_builder = req_builder.query(&[("executedActivityAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.executed_activity_before {
        req_builder = req_builder.query(&[("executedActivityBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.executed_job_after {
        req_builder = req_builder.query(&[("executedJobAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.executed_job_before {
        req_builder = req_builder.query(&[("executedJobBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.started_by {
        req_builder = req_builder.query(&[("startedBy", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.super_process_instance_id {
        req_builder = req_builder.query(&[("superProcessInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.sub_process_instance_id {
        req_builder = req_builder.query(&[("subProcessInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.super_case_instance_id {
        req_builder = req_builder.query(&[("superCaseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.sub_case_instance_id {
        req_builder = req_builder.query(&[("subCaseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_instance_id {
        req_builder = req_builder.query(&[("caseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_id_in {
        req_builder = req_builder.query(&[("activityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.executed_activity_id_in {
        req_builder = req_builder.query(&[("executedActivityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.active_activity_id_in {
        req_builder = req_builder.query(&[("activeActivityIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.active {
        req_builder = req_builder.query(&[("active", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.suspended {
        req_builder = req_builder.query(&[("suspended", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.completed {
        req_builder = req_builder.query(&[("completed", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.externally_terminated {
        req_builder = req_builder.query(&[("externallyTerminated", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.internally_terminated {
        req_builder = req_builder.query(&[("internallyTerminated", &param_value.to_string())]);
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

/// Queries for historic process instances that fulfill the given parameters. This method is slightly more powerful than the [Get Process Instance](#tag/Historic-Process-Instance/operation/getHistoricProcessInstances) because it allows filtering by multiple process variables of types `String`, `Number` or `Boolean`.
pub async fn query_historic_process_instances(configuration: &configuration::Configuration, params: QueryHistoricProcessInstancesParams) -> Result<Vec<models::HistoricProcessInstanceDto>, Error<QueryHistoricProcessInstancesError>> {

    let uri_str = format!("{}/history/process-instance", configuration.base_path);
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
    req_builder = req_builder.json(&params.historic_process_instance_query_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricProcessInstanceDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricProcessInstanceDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for the number of historic process instances that fulfill the given parameters. This method takes the same message body as the [Get Process Instances (POST)](#tag/Historic-Process-Instance/operation/queryHistoricProcessInstances) method and therefore it is slightly more powerful than the [Get Process Instance Count](#tag/Historic-Process-Instance/operation/getHistoricProcessInstancesCount) method.
pub async fn query_historic_process_instances_count(configuration: &configuration::Configuration, params: QueryHistoricProcessInstancesCountParams) -> Result<models::CountResultDto, Error<QueryHistoricProcessInstancesCountError>> {

    let uri_str = format!("{}/history/process-instance/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.historic_process_instance_query_dto);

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

/// Sets the removal time to multiple historic process instances asynchronously (batch).  At least `historicProcessInstanceIds` or `historicProcessInstanceQuery` has to be provided. If both are provided, all instances matching query criterion and instances from the list will be updated with a removal time.
pub async fn set_removal_time_async(configuration: &configuration::Configuration, params: SetRemovalTimeAsyncParams) -> Result<models::BatchDto, Error<SetRemovalTimeAsyncError>> {

    let uri_str = format!("{}/history/process-instance/set-removal-time", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.set_removal_time_to_historic_process_instances_dto);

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


impl crate::error::ErrorEntity for DeleteHistoricProcessInstanceError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for DeleteHistoricProcessInstancesAsyncError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for DeleteHistoricVariableInstancesOfHistoricProcessInstanceError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetHistoricProcessInstanceError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetHistoricProcessInstanceDurationReportError {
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

impl crate::error::ErrorEntity for GetHistoricProcessInstancesError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetHistoricProcessInstancesCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for QueryHistoricProcessInstancesError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for QueryHistoricProcessInstancesCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for SetRemovalTimeAsyncError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}
