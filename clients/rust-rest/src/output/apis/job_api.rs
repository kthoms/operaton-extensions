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

/// struct for passing parameters to the method [`delete_job`]
#[derive(Clone, Debug)]
pub struct DeleteJobParams {
    /// The id of the job to be deleted.
    pub id: String
}

impl DeleteJobParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`execute_job`]
#[derive(Clone, Debug)]
pub struct ExecuteJobParams {
    /// The id of the job to be executed.
    pub id: String
}

impl ExecuteJobParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_job`]
#[derive(Clone, Debug)]
pub struct GetJobParams {
    /// The id of the job to be retrieved.
    pub id: String
}

impl GetJobParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_jobs`]
#[derive(Clone, Debug, Default)]
pub struct GetJobsParams {
    /// Filter by job id.
    pub job_id: Option<String>,
    /// Filter by a comma-separated list of job ids.
    pub job_ids: Option<String>,
    /// Only select jobs which exist for the given job definition.
    pub job_definition_id: Option<String>,
    /// Only select jobs which exist for the given process instance.
    pub process_instance_id: Option<String>,
    /// Only select jobs which exist for the given comma-separated list of process instance ids.
    pub process_instance_ids: Option<String>,
    /// Only select jobs which exist for the given execution.
    pub execution_id: Option<String>,
    /// Filter by the id of the process definition the jobs run on.
    pub process_definition_id: Option<String>,
    /// Filter by the key of the process definition the jobs run on.
    pub process_definition_key: Option<String>,
    /// Only select jobs which exist for an activity with the given id.
    pub activity_id: Option<String>,
    /// Only select jobs which have retries left. Value may only be `true`, as `false` is the default behavior.
    pub with_retries_left: Option<bool>,
    /// Only select jobs which are executable, i.e., retries > 0 and due date is `null` or due date is in the past. Value may only be `true`, as `false` is the default behavior.
    pub executable: Option<bool>,
    /// Only select jobs that are timers. Cannot be used together with `messages`. Value may only be `true`, as `false` is the default behavior.
    pub timers: Option<bool>,
    /// Only select jobs that are messages. Cannot be used together with `timers`. Value may only be `true`, as `false` is the default behavior.
    pub messages: Option<bool>,
    /// Only select jobs where the due date is lower or higher than the given date. Due date expressions are comma-separated and are structured as follows:  A valid condition value has the form `operator_value`. `operator` is the comparison operator to be used and `value` the date value as string.  Valid operator values are: `gt` - greater than; `lt` - lower than. `value` may not contain underscore or comma characters.
    pub due_dates: Option<String>,
    /// Only select jobs created before or after the given date.  Create time expressions are comma-separated and are structured as follows:  A valid condition value has the form `operator_value`. `operator` is the comparison operator to be used and `value` the date value as string.  Valid operator values are: `gt` - greater than; `lt` - lower than. `value` may not contain underscore or comma characters.
    pub create_times: Option<String>,
    /// Only select jobs that failed due to an exception. Value may only be `true`, as `false` is the default behavior.
    pub with_exception: Option<bool>,
    /// Only select jobs that failed due to an exception with the given message.
    pub exception_message: Option<String>,
    /// Only select jobs that failed due to an exception at an activity with the given id.
    pub failed_activity_id: Option<String>,
    /// Only select jobs which have no retries left. Value may only be `true`, as `false` is the default behavior.
    pub no_retries_left: Option<bool>,
    /// Only include active jobs. Value may only be `true`, as `false` is the default behavior.
    pub active: Option<bool>,
    /// Only include suspended jobs. Value may only be `true`, as `false` is the default behavior.
    pub suspended: Option<bool>,
    /// Only include jobs with a priority lower than or equal to the given value. Value must be a valid `long` value.
    pub priority_lower_than_or_equals: Option<i64>,
    /// Only include jobs with a priority higher than or equal to the given value. Value must be a valid `long` value.
    pub priority_higher_than_or_equals: Option<i64>,
    /// Only include jobs which belong to one of the passed comma-separated tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include jobs which belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    pub without_tenant_id: Option<bool>,
    /// Include jobs which belong to no tenant. Can be used in combination with `tenantIdIn`. Value may only be `true`, as `false` is the default behavior.
    pub include_jobs_without_tenant_id: Option<bool>,
    /// Only select jobs which are acquired, i.e.,  lock expiration date is not null, lock expiration date is in future. Value may only be `true`, as `false` is the default behavior. This does not take account if the job is suspended. This filter can be used with the suspension filter.
    pub acquired: Option<bool>,
    /// Sort the results lexicographically by a given criterion. Must be used in conjunction with the sortOrder parameter.
    pub sort_by: Option<String>,
    /// Sort the results in a given order. Values may be asc for ascending order or desc for descending order. Must be used in conjunction with the sortBy parameter.
    pub sort_order: Option<String>,
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>
}

/// struct for passing parameters to the method [`get_jobs_count`]
#[derive(Clone, Debug, Default)]
pub struct GetJobsCountParams {
    /// Filter by job id.
    pub job_id: Option<String>,
    /// Filter by a comma-separated list of job ids.
    pub job_ids: Option<String>,
    /// Only select jobs which exist for the given job definition.
    pub job_definition_id: Option<String>,
    /// Only select jobs which exist for the given process instance.
    pub process_instance_id: Option<String>,
    /// Only select jobs which exist for the given comma-separated list of process instance ids.
    pub process_instance_ids: Option<String>,
    /// Only select jobs which exist for the given execution.
    pub execution_id: Option<String>,
    /// Filter by the id of the process definition the jobs run on.
    pub process_definition_id: Option<String>,
    /// Filter by the key of the process definition the jobs run on.
    pub process_definition_key: Option<String>,
    /// Only select jobs which exist for an activity with the given id.
    pub activity_id: Option<String>,
    /// Only select jobs which have retries left. Value may only be `true`, as `false` is the default behavior.
    pub with_retries_left: Option<bool>,
    /// Only select jobs which are executable, i.e., retries > 0 and due date is `null` or due date is in the past. Value may only be `true`, as `false` is the default behavior.
    pub executable: Option<bool>,
    /// Only select jobs that are timers. Cannot be used together with `messages`. Value may only be `true`, as `false` is the default behavior.
    pub timers: Option<bool>,
    /// Only select jobs that are messages. Cannot be used together with `timers`. Value may only be `true`, as `false` is the default behavior.
    pub messages: Option<bool>,
    /// Only select jobs where the due date is lower or higher than the given date. Due date expressions are comma-separated and are structured as follows:  A valid condition value has the form `operator_value`. `operator` is the comparison operator to be used and `value` the date value as string.  Valid operator values are: `gt` - greater than; `lt` - lower than. `value` may not contain underscore or comma characters.
    pub due_dates: Option<String>,
    /// Only select jobs created before or after the given date.  Create time expressions are comma-separated and are structured as follows:  A valid condition value has the form `operator_value`. `operator` is the comparison operator to be used and `value` the date value as string.  Valid operator values are: `gt` - greater than; `lt` - lower than. `value` may not contain underscore or comma characters.
    pub create_times: Option<String>,
    /// Only select jobs that failed due to an exception. Value may only be `true`, as `false` is the default behavior.
    pub with_exception: Option<bool>,
    /// Only select jobs that failed due to an exception with the given message.
    pub exception_message: Option<String>,
    /// Only select jobs that failed due to an exception at an activity with the given id.
    pub failed_activity_id: Option<String>,
    /// Only select jobs which have no retries left. Value may only be `true`, as `false` is the default behavior.
    pub no_retries_left: Option<bool>,
    /// Only include active jobs. Value may only be `true`, as `false` is the default behavior.
    pub active: Option<bool>,
    /// Only include suspended jobs. Value may only be `true`, as `false` is the default behavior.
    pub suspended: Option<bool>,
    /// Only include jobs with a priority lower than or equal to the given value. Value must be a valid `long` value.
    pub priority_lower_than_or_equals: Option<i64>,
    /// Only include jobs with a priority higher than or equal to the given value. Value must be a valid `long` value.
    pub priority_higher_than_or_equals: Option<i64>,
    /// Only include jobs which belong to one of the passed comma-separated tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include jobs which belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    pub without_tenant_id: Option<bool>,
    /// Include jobs which belong to no tenant. Can be used in combination with `tenantIdIn`. Value may only be `true`, as `false` is the default behavior.
    pub include_jobs_without_tenant_id: Option<bool>,
    /// Only select jobs which are acquired, i.e.,  lock expiration date is not null, lock expiration date is in future. Value may only be `true`, as `false` is the default behavior. This does not take account if the job is suspended. This filter can be used with the suspension filter.
    pub acquired: Option<bool>
}

/// struct for passing parameters to the method [`get_stacktrace`]
#[derive(Clone, Debug)]
pub struct GetStacktraceParams {
    /// The id of the job to get the exception stacktrace for.
    pub id: String
}

impl GetStacktraceParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`query_jobs`]
#[derive(Clone, Debug, Default)]
pub struct QueryJobsParams {
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>,
    pub job_query_dto: Option<models::JobQueryDto>
}

/// struct for passing parameters to the method [`query_jobs_count`]
#[derive(Clone, Debug, Default)]
pub struct QueryJobsCountParams {
    pub job_query_dto: Option<models::JobQueryDto>
}

/// struct for passing parameters to the method [`recalculate_duedate`]
#[derive(Clone, Debug)]
pub struct RecalculateDuedateParams {
    /// The id of the job to be updated.
    pub id: String,
    /// Recalculate the due date based on the creation date of the job or the current date. Value may only be `false`, as `true` is the default behavior. 
    pub creation_date_based: Option<bool>
}

impl RecalculateDuedateParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, creation_date_based: None }
    }
}

/// struct for passing parameters to the method [`set_job_duedate`]
#[derive(Clone, Debug)]
pub struct SetJobDuedateParams {
    /// The id of the job to be updated.
    pub id: String,
    pub job_duedate_dto: Option<models::JobDuedateDto>
}

impl SetJobDuedateParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, job_duedate_dto: None }
    }
}

/// struct for passing parameters to the method [`set_job_priority`]
#[derive(Clone, Debug)]
pub struct SetJobPriorityParams {
    /// The id of the job to be updated.
    pub id: String,
    pub priority_dto: Option<models::PriorityDto>
}

impl SetJobPriorityParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, priority_dto: None }
    }
}

/// struct for passing parameters to the method [`set_job_retries`]
#[derive(Clone, Debug)]
pub struct SetJobRetriesParams {
    /// The id of the job to be updated.
    pub id: String,
    pub job_retries_dto: Option<models::JobRetriesDto>
}

impl SetJobRetriesParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, job_retries_dto: None }
    }
}

/// struct for passing parameters to the method [`set_job_retries_async_operation`]
#[derive(Clone, Debug, Default)]
pub struct SetJobRetriesAsyncOperationParams {
    pub set_job_retries_dto: Option<models::SetJobRetriesDto>
}

/// struct for passing parameters to the method [`update_job_suspension_state`]
#[derive(Clone, Debug)]
pub struct UpdateJobSuspensionStateParams {
    /// The id of the job to activate or suspend.
    pub id: String,
    pub suspension_state_dto: Option<models::SuspensionStateDto>
}

impl UpdateJobSuspensionStateParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, suspension_state_dto: None }
    }
}

/// struct for passing parameters to the method [`update_suspension_state_by`]
#[derive(Clone, Debug, Default)]
pub struct UpdateSuspensionStateByParams {
    pub job_suspension_state_dto: Option<models::JobSuspensionStateDto>
}


/// struct for typed errors of method [`delete_job`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum DeleteJobError {
    Status404(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`execute_job`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum ExecuteJobError {
    Status404(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_job`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetJobError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_jobs`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetJobsError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_jobs_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetJobsCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_stacktrace`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetStacktraceError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_jobs`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryJobsError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_jobs_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryJobsCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`recalculate_duedate`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum RecalculateDuedateError {
    Status404(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`set_job_duedate`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum SetJobDuedateError {
    Status404(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`set_job_priority`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum SetJobPriorityError {
    Status404(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`set_job_retries`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum SetJobRetriesError {
    Status404(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`set_job_retries_async_operation`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum SetJobRetriesAsyncOperationError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`update_job_suspension_state`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum UpdateJobSuspensionStateError {
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`update_suspension_state_by`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum UpdateSuspensionStateByError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Deletes a job by id.
pub async fn delete_job(configuration: &configuration::Configuration, params: DeleteJobParams) -> Result<(), Error<DeleteJobError>> {

    let uri_str = format!("{}/job/{id}", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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

/// Executes a job by id. **Note:** The execution of the job happens synchronously in the same thread.
pub async fn execute_job(configuration: &configuration::Configuration, params: ExecuteJobParams) -> Result<(), Error<ExecuteJobError>> {

    let uri_str = format!("{}/job/{id}/execute", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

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

/// Retrieves a job by id, according to the `Job` interface in the engine.
pub async fn get_job(configuration: &configuration::Configuration, params: GetJobParams) -> Result<models::JobDto, Error<GetJobError>> {

    let uri_str = format!("{}/job/{id}", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::JobDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::JobDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for jobs that fulfill given parameters. The size of the result set can be retrieved by using the [Get Job Count](#tag/Job/operation/getJobsCount) method.
pub async fn get_jobs(configuration: &configuration::Configuration, params: GetJobsParams) -> Result<Vec<models::JobDto>, Error<GetJobsError>> {

    let uri_str = format!("{}/job", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.job_id {
        req_builder = req_builder.query(&[("jobId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.job_ids {
        req_builder = req_builder.query(&[("jobIds", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.job_definition_id {
        req_builder = req_builder.query(&[("jobDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_ids {
        req_builder = req_builder.query(&[("processInstanceIds", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_id {
        req_builder = req_builder.query(&[("activityId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.with_retries_left {
        req_builder = req_builder.query(&[("withRetriesLeft", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.executable {
        req_builder = req_builder.query(&[("executable", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.timers {
        req_builder = req_builder.query(&[("timers", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.messages {
        req_builder = req_builder.query(&[("messages", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.due_dates {
        req_builder = req_builder.query(&[("dueDates", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.create_times {
        req_builder = req_builder.query(&[("createTimes", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.with_exception {
        req_builder = req_builder.query(&[("withException", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.exception_message {
        req_builder = req_builder.query(&[("exceptionMessage", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.failed_activity_id {
        req_builder = req_builder.query(&[("failedActivityId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.no_retries_left {
        req_builder = req_builder.query(&[("noRetriesLeft", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.active {
        req_builder = req_builder.query(&[("active", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.suspended {
        req_builder = req_builder.query(&[("suspended", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.priority_lower_than_or_equals {
        req_builder = req_builder.query(&[("priorityLowerThanOrEquals", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.priority_higher_than_or_equals {
        req_builder = req_builder.query(&[("priorityHigherThanOrEquals", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.include_jobs_without_tenant_id {
        req_builder = req_builder.query(&[("includeJobsWithoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.acquired {
        req_builder = req_builder.query(&[("acquired", &param_value.to_string())]);
    }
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::JobDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::JobDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for the number of jobs that fulfill given parameters. Takes the same parameters as the [Get Jobs](#tag/Job/operation/getJobs) method.
pub async fn get_jobs_count(configuration: &configuration::Configuration, params: GetJobsCountParams) -> Result<models::CountResultDto, Error<GetJobsCountError>> {

    let uri_str = format!("{}/job/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.job_id {
        req_builder = req_builder.query(&[("jobId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.job_ids {
        req_builder = req_builder.query(&[("jobIds", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.job_definition_id {
        req_builder = req_builder.query(&[("jobDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_ids {
        req_builder = req_builder.query(&[("processInstanceIds", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_id {
        req_builder = req_builder.query(&[("activityId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.with_retries_left {
        req_builder = req_builder.query(&[("withRetriesLeft", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.executable {
        req_builder = req_builder.query(&[("executable", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.timers {
        req_builder = req_builder.query(&[("timers", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.messages {
        req_builder = req_builder.query(&[("messages", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.due_dates {
        req_builder = req_builder.query(&[("dueDates", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.create_times {
        req_builder = req_builder.query(&[("createTimes", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.with_exception {
        req_builder = req_builder.query(&[("withException", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.exception_message {
        req_builder = req_builder.query(&[("exceptionMessage", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.failed_activity_id {
        req_builder = req_builder.query(&[("failedActivityId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.no_retries_left {
        req_builder = req_builder.query(&[("noRetriesLeft", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.active {
        req_builder = req_builder.query(&[("active", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.suspended {
        req_builder = req_builder.query(&[("suspended", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.priority_lower_than_or_equals {
        req_builder = req_builder.query(&[("priorityLowerThanOrEquals", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.priority_higher_than_or_equals {
        req_builder = req_builder.query(&[("priorityHigherThanOrEquals", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.include_jobs_without_tenant_id {
        req_builder = req_builder.query(&[("includeJobsWithoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.acquired {
        req_builder = req_builder.query(&[("acquired", &param_value.to_string())]);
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

/// Retrieves the exception stacktrace corresponding to the passed job id.
pub async fn get_stacktrace(configuration: &configuration::Configuration, params: GetStacktraceParams) -> Result<Option<String>, Error<GetStacktraceError>> {

    let uri_str = format!("{}/job/{id}/stacktrace", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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
        if status == reqwest::StatusCode::NO_CONTENT {
            return Ok(None);
        }
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)).map(Some),
            ContentType::Text => return Ok(Some(content)),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `String`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for jobs that fulfill given parameters. This method is slightly more powerful than the [Get Jobs](#tag/Job/operation/getJobs) method because it allows filtering by multiple jobs of types `String`, `Number` or `Boolean`.
pub async fn query_jobs(configuration: &configuration::Configuration, params: QueryJobsParams) -> Result<Vec<models::JobDto>, Error<QueryJobsError>> {

    let uri_str = format!("{}/job", configuration.base_path);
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
    req_builder = req_builder.json(&params.job_query_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::JobDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::JobDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for jobs that fulfill given parameters. This method takes the same message body as the [Get Jobs POST](#tag/Job/operation/queryJobs) method and therefore it is slightly more powerful than the [Get Job Count](#tag/Job/operation/getJobsCount) method.
pub async fn query_jobs_count(configuration: &configuration::Configuration, params: QueryJobsCountParams) -> Result<models::CountResultDto, Error<QueryJobsCountError>> {

    let uri_str = format!("{}/job/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.job_query_dto);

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

/// Recalculates the due date of a job by id.
pub async fn recalculate_duedate(configuration: &configuration::Configuration, params: RecalculateDuedateParams) -> Result<(), Error<RecalculateDuedateError>> {

    let uri_str = format!("{}/job/{id}/duedate/recalculate", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref param_value) = params.creation_date_based {
        req_builder = req_builder.query(&[("creationDateBased", &param_value.to_string())]);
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

/// Updates the due date of a job by id.
pub async fn set_job_duedate(configuration: &configuration::Configuration, params: SetJobDuedateParams) -> Result<(), Error<SetJobDuedateError>> {

    let uri_str = format!("{}/job/{id}/duedate", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.job_duedate_dto);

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

/// Sets the execution priority of a job by id.
pub async fn set_job_priority(configuration: &configuration::Configuration, params: SetJobPriorityParams) -> Result<(), Error<SetJobPriorityError>> {

    let uri_str = format!("{}/job/{id}/priority", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.priority_dto);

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

/// Sets the retries of the job to the given number of retries by id.
pub async fn set_job_retries(configuration: &configuration::Configuration, params: SetJobRetriesParams) -> Result<(), Error<SetJobRetriesError>> {

    let uri_str = format!("{}/job/{id}/retries", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.job_retries_dto);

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

/// Create a batch to set retries of jobs asynchronously.
pub async fn set_job_retries_async_operation(configuration: &configuration::Configuration, params: SetJobRetriesAsyncOperationParams) -> Result<models::BatchDto, Error<SetJobRetriesAsyncOperationError>> {

    let uri_str = format!("{}/job/retries", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.set_job_retries_dto);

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

/// Activates or suspends a given job by id.
pub async fn update_job_suspension_state(configuration: &configuration::Configuration, params: UpdateJobSuspensionStateParams) -> Result<(), Error<UpdateJobSuspensionStateError>> {

    let uri_str = format!("{}/job/{id}/suspended", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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

/// Activates or suspends jobs matching the given criterion. This can only be on of: * `jobDefinitionId` * `processDefinitionId` * `processInstanceId` * `processDefinitionKey`
pub async fn update_suspension_state_by(configuration: &configuration::Configuration, params: UpdateSuspensionStateByParams) -> Result<(), Error<UpdateSuspensionStateByError>> {

    let uri_str = format!("{}/job/suspended", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.job_suspension_state_dto);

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


impl crate::error::ErrorEntity for DeleteJobError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for ExecuteJobError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetJobError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetJobsError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetJobsCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetStacktraceError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for QueryJobsError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for QueryJobsCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for RecalculateDuedateError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for SetJobDuedateError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for SetJobPriorityError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for SetJobRetriesError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for SetJobRetriesAsyncOperationError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for UpdateJobSuspensionStateError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for UpdateSuspensionStateByError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}
