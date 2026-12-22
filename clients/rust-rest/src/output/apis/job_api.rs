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
pub async fn delete_job(configuration: &configuration::Configuration, id: &str) -> Result<(), Error<DeleteJobError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/job/{id}", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::DELETE, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<DeleteJobError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Executes a job by id. **Note:** The execution of the job happens synchronously in the same thread.
pub async fn execute_job(configuration: &configuration::Configuration, id: &str) -> Result<(), Error<ExecuteJobError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/job/{id}/execute", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<ExecuteJobError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves a job by id, according to the `Job` interface in the engine.
pub async fn get_job(configuration: &configuration::Configuration, id: &str) -> Result<models::JobDto, Error<GetJobError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/job/{id}", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => serde_json::from_str(&content).map_err(|e| Error::unreadable(status, &url, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::JobDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::JobDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetJobError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for jobs that fulfill given parameters. The size of the result set can be retrieved by using the [Get Job Count](#tag/Job/operation/getJobsCount) method.
pub async fn get_jobs(configuration: &configuration::Configuration, job_id: Option<&str>, job_ids: Option<&str>, job_definition_id: Option<&str>, process_instance_id: Option<&str>, process_instance_ids: Option<&str>, execution_id: Option<&str>, process_definition_id: Option<&str>, process_definition_key: Option<&str>, activity_id: Option<&str>, with_retries_left: Option<bool>, executable: Option<bool>, timers: Option<bool>, messages: Option<bool>, due_dates: Option<&str>, create_times: Option<&str>, with_exception: Option<bool>, exception_message: Option<&str>, failed_activity_id: Option<&str>, no_retries_left: Option<bool>, active: Option<bool>, suspended: Option<bool>, priority_lower_than_or_equals: Option<i64>, priority_higher_than_or_equals: Option<i64>, tenant_id_in: Option<&str>, without_tenant_id: Option<bool>, include_jobs_without_tenant_id: Option<bool>, acquired: Option<bool>, sort_by: Option<&str>, sort_order: Option<&str>, first_result: Option<i32>, max_results: Option<i32>) -> Result<Vec<models::JobDto>, Error<GetJobsError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_job_id = job_id;
    let p_query_job_ids = job_ids;
    let p_query_job_definition_id = job_definition_id;
    let p_query_process_instance_id = process_instance_id;
    let p_query_process_instance_ids = process_instance_ids;
    let p_query_execution_id = execution_id;
    let p_query_process_definition_id = process_definition_id;
    let p_query_process_definition_key = process_definition_key;
    let p_query_activity_id = activity_id;
    let p_query_with_retries_left = with_retries_left;
    let p_query_executable = executable;
    let p_query_timers = timers;
    let p_query_messages = messages;
    let p_query_due_dates = due_dates;
    let p_query_create_times = create_times;
    let p_query_with_exception = with_exception;
    let p_query_exception_message = exception_message;
    let p_query_failed_activity_id = failed_activity_id;
    let p_query_no_retries_left = no_retries_left;
    let p_query_active = active;
    let p_query_suspended = suspended;
    let p_query_priority_lower_than_or_equals = priority_lower_than_or_equals;
    let p_query_priority_higher_than_or_equals = priority_higher_than_or_equals;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_without_tenant_id = without_tenant_id;
    let p_query_include_jobs_without_tenant_id = include_jobs_without_tenant_id;
    let p_query_acquired = acquired;
    let p_query_sort_by = sort_by;
    let p_query_sort_order = sort_order;
    let p_query_first_result = first_result;
    let p_query_max_results = max_results;

    let uri_str = format!("{}/job", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_job_id {
        req_builder = req_builder.query(&[("jobId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_job_ids {
        req_builder = req_builder.query(&[("jobIds", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_job_definition_id {
        req_builder = req_builder.query(&[("jobDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_ids {
        req_builder = req_builder.query(&[("processInstanceIds", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_activity_id {
        req_builder = req_builder.query(&[("activityId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_with_retries_left {
        req_builder = req_builder.query(&[("withRetriesLeft", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_executable {
        req_builder = req_builder.query(&[("executable", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_timers {
        req_builder = req_builder.query(&[("timers", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_messages {
        req_builder = req_builder.query(&[("messages", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_due_dates {
        req_builder = req_builder.query(&[("dueDates", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_create_times {
        req_builder = req_builder.query(&[("createTimes", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_with_exception {
        req_builder = req_builder.query(&[("withException", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_exception_message {
        req_builder = req_builder.query(&[("exceptionMessage", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_failed_activity_id {
        req_builder = req_builder.query(&[("failedActivityId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_no_retries_left {
        req_builder = req_builder.query(&[("noRetriesLeft", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_active {
        req_builder = req_builder.query(&[("active", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_suspended {
        req_builder = req_builder.query(&[("suspended", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_priority_lower_than_or_equals {
        req_builder = req_builder.query(&[("priorityLowerThanOrEquals", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_priority_higher_than_or_equals {
        req_builder = req_builder.query(&[("priorityHigherThanOrEquals", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_include_jobs_without_tenant_id {
        req_builder = req_builder.query(&[("includeJobsWithoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_acquired {
        req_builder = req_builder.query(&[("acquired", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_sort_by {
        req_builder = req_builder.query(&[("sortBy", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_sort_order {
        req_builder = req_builder.query(&[("sortOrder", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_first_result {
        req_builder = req_builder.query(&[("firstResult", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_max_results {
        req_builder = req_builder.query(&[("maxResults", &param_value.to_string())]);
    }
    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => serde_json::from_str(&content).map_err(|e| Error::unreadable(status, &url, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::JobDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::JobDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetJobsError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for the number of jobs that fulfill given parameters. Takes the same parameters as the [Get Jobs](#tag/Job/operation/getJobs) method.
pub async fn get_jobs_count(configuration: &configuration::Configuration, job_id: Option<&str>, job_ids: Option<&str>, job_definition_id: Option<&str>, process_instance_id: Option<&str>, process_instance_ids: Option<&str>, execution_id: Option<&str>, process_definition_id: Option<&str>, process_definition_key: Option<&str>, activity_id: Option<&str>, with_retries_left: Option<bool>, executable: Option<bool>, timers: Option<bool>, messages: Option<bool>, due_dates: Option<&str>, create_times: Option<&str>, with_exception: Option<bool>, exception_message: Option<&str>, failed_activity_id: Option<&str>, no_retries_left: Option<bool>, active: Option<bool>, suspended: Option<bool>, priority_lower_than_or_equals: Option<i64>, priority_higher_than_or_equals: Option<i64>, tenant_id_in: Option<&str>, without_tenant_id: Option<bool>, include_jobs_without_tenant_id: Option<bool>, acquired: Option<bool>) -> Result<models::CountResultDto, Error<GetJobsCountError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_job_id = job_id;
    let p_query_job_ids = job_ids;
    let p_query_job_definition_id = job_definition_id;
    let p_query_process_instance_id = process_instance_id;
    let p_query_process_instance_ids = process_instance_ids;
    let p_query_execution_id = execution_id;
    let p_query_process_definition_id = process_definition_id;
    let p_query_process_definition_key = process_definition_key;
    let p_query_activity_id = activity_id;
    let p_query_with_retries_left = with_retries_left;
    let p_query_executable = executable;
    let p_query_timers = timers;
    let p_query_messages = messages;
    let p_query_due_dates = due_dates;
    let p_query_create_times = create_times;
    let p_query_with_exception = with_exception;
    let p_query_exception_message = exception_message;
    let p_query_failed_activity_id = failed_activity_id;
    let p_query_no_retries_left = no_retries_left;
    let p_query_active = active;
    let p_query_suspended = suspended;
    let p_query_priority_lower_than_or_equals = priority_lower_than_or_equals;
    let p_query_priority_higher_than_or_equals = priority_higher_than_or_equals;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_without_tenant_id = without_tenant_id;
    let p_query_include_jobs_without_tenant_id = include_jobs_without_tenant_id;
    let p_query_acquired = acquired;

    let uri_str = format!("{}/job/count", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_job_id {
        req_builder = req_builder.query(&[("jobId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_job_ids {
        req_builder = req_builder.query(&[("jobIds", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_job_definition_id {
        req_builder = req_builder.query(&[("jobDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_ids {
        req_builder = req_builder.query(&[("processInstanceIds", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_activity_id {
        req_builder = req_builder.query(&[("activityId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_with_retries_left {
        req_builder = req_builder.query(&[("withRetriesLeft", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_executable {
        req_builder = req_builder.query(&[("executable", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_timers {
        req_builder = req_builder.query(&[("timers", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_messages {
        req_builder = req_builder.query(&[("messages", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_due_dates {
        req_builder = req_builder.query(&[("dueDates", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_create_times {
        req_builder = req_builder.query(&[("createTimes", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_with_exception {
        req_builder = req_builder.query(&[("withException", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_exception_message {
        req_builder = req_builder.query(&[("exceptionMessage", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_failed_activity_id {
        req_builder = req_builder.query(&[("failedActivityId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_no_retries_left {
        req_builder = req_builder.query(&[("noRetriesLeft", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_active {
        req_builder = req_builder.query(&[("active", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_suspended {
        req_builder = req_builder.query(&[("suspended", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_priority_lower_than_or_equals {
        req_builder = req_builder.query(&[("priorityLowerThanOrEquals", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_priority_higher_than_or_equals {
        req_builder = req_builder.query(&[("priorityHigherThanOrEquals", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_include_jobs_without_tenant_id {
        req_builder = req_builder.query(&[("includeJobsWithoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_acquired {
        req_builder = req_builder.query(&[("acquired", &param_value.to_string())]);
    }
    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => serde_json::from_str(&content).map_err(|e| Error::unreadable(status, &url, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::CountResultDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::CountResultDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetJobsCountError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the exception stacktrace corresponding to the passed job id.
pub async fn get_stacktrace(configuration: &configuration::Configuration, id: &str) -> Result<String, Error<GetStacktraceError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/job/{id}/stacktrace", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => serde_json::from_str(&content).map_err(|e| Error::unreadable(status, &url, &content, e)),
            ContentType::Text => return Ok(content),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `String`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetStacktraceError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for jobs that fulfill given parameters. This method is slightly more powerful than the [Get Jobs](#tag/Job/operation/getJobs) method because it allows filtering by multiple jobs of types `String`, `Number` or `Boolean`.
pub async fn query_jobs(configuration: &configuration::Configuration, first_result: Option<i32>, max_results: Option<i32>, job_query_dto: Option<models::JobQueryDto>) -> Result<Vec<models::JobDto>, Error<QueryJobsError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_first_result = first_result;
    let p_query_max_results = max_results;
    let p_body_job_query_dto = job_query_dto;

    let uri_str = format!("{}/job", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref param_value) = p_query_first_result {
        req_builder = req_builder.query(&[("firstResult", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_max_results {
        req_builder = req_builder.query(&[("maxResults", &param_value.to_string())]);
    }
    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_job_query_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => serde_json::from_str(&content).map_err(|e| Error::unreadable(status, &url, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::JobDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::JobDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<QueryJobsError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for jobs that fulfill given parameters. This method takes the same message body as the [Get Jobs POST](#tag/Job/operation/queryJobs) method and therefore it is slightly more powerful than the [Get Job Count](#tag/Job/operation/getJobsCount) method.
pub async fn query_jobs_count(configuration: &configuration::Configuration, job_query_dto: Option<models::JobQueryDto>) -> Result<models::CountResultDto, Error<QueryJobsCountError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_body_job_query_dto = job_query_dto;

    let uri_str = format!("{}/job/count", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_job_query_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => serde_json::from_str(&content).map_err(|e| Error::unreadable(status, &url, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::CountResultDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::CountResultDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<QueryJobsCountError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Recalculates the due date of a job by id.
pub async fn recalculate_duedate(configuration: &configuration::Configuration, id: &str, creation_date_based: Option<bool>) -> Result<(), Error<RecalculateDuedateError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_query_creation_date_based = creation_date_based;

    let uri_str = format!("{}/job/{id}/duedate/recalculate", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref param_value) = p_query_creation_date_based {
        req_builder = req_builder.query(&[("creationDateBased", &param_value.to_string())]);
    }
    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<RecalculateDuedateError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Updates the due date of a job by id.
pub async fn set_job_duedate(configuration: &configuration::Configuration, id: &str, job_duedate_dto: Option<models::JobDuedateDto>) -> Result<(), Error<SetJobDuedateError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_job_duedate_dto = job_duedate_dto;

    let uri_str = format!("{}/job/{id}/duedate", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_job_duedate_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<SetJobDuedateError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Sets the execution priority of a job by id.
pub async fn set_job_priority(configuration: &configuration::Configuration, id: &str, priority_dto: Option<models::PriorityDto>) -> Result<(), Error<SetJobPriorityError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_priority_dto = priority_dto;

    let uri_str = format!("{}/job/{id}/priority", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_priority_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<SetJobPriorityError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Sets the retries of the job to the given number of retries by id.
pub async fn set_job_retries(configuration: &configuration::Configuration, id: &str, job_retries_dto: Option<models::JobRetriesDto>) -> Result<(), Error<SetJobRetriesError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_job_retries_dto = job_retries_dto;

    let uri_str = format!("{}/job/{id}/retries", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_job_retries_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<SetJobRetriesError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Create a batch to set retries of jobs asynchronously.
pub async fn set_job_retries_async_operation(configuration: &configuration::Configuration, set_job_retries_dto: Option<models::SetJobRetriesDto>) -> Result<models::BatchDto, Error<SetJobRetriesAsyncOperationError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_body_set_job_retries_dto = set_job_retries_dto;

    let uri_str = format!("{}/job/retries", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_set_job_retries_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => serde_json::from_str(&content).map_err(|e| Error::unreadable(status, &url, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::BatchDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::BatchDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<SetJobRetriesAsyncOperationError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Activates or suspends a given job by id.
pub async fn update_job_suspension_state(configuration: &configuration::Configuration, id: &str, suspension_state_dto: Option<models::SuspensionStateDto>) -> Result<(), Error<UpdateJobSuspensionStateError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_suspension_state_dto = suspension_state_dto;

    let uri_str = format!("{}/job/{id}/suspended", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_suspension_state_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<UpdateJobSuspensionStateError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Activates or suspends jobs matching the given criterion. This can only be on of: * `jobDefinitionId` * `processDefinitionId` * `processInstanceId` * `processDefinitionKey`
pub async fn update_suspension_state_by(configuration: &configuration::Configuration, job_suspension_state_dto: Option<models::JobSuspensionStateDto>) -> Result<(), Error<UpdateSuspensionStateByError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_body_job_suspension_state_dto = job_suspension_state_dto;

    let uri_str = format!("{}/job/suspended", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_job_suspension_state_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<UpdateSuspensionStateByError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

