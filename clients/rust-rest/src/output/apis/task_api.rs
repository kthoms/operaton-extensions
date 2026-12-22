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


/// struct for typed errors of method [`claim`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum ClaimError {
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`complete`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum CompleteError {
    Status400(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`create_task`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum CreateTaskError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`delegate_task`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum DelegateTaskError {
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`delete_task`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum DeleteTaskError {
    Status400(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_deployed_form`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetDeployedFormError {
    Status400(models::ExceptionDto),
    Status403(models::AuthorizationExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_form`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetFormError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_form_variables`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetFormVariablesError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_rendered_form`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetRenderedFormError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_task`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetTaskError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_task_count_by_candidate_group`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetTaskCountByCandidateGroupError {
    Status400(models::ExceptionDto),
    Status403(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_tasks`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetTasksError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_tasks_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetTasksCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`handle_bpmn_error`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum HandleBpmnErrorError {
    Status400(models::ExceptionDto),
    Status403(models::AuthorizationExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`handle_escalation`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum HandleEscalationError {
    Status400(models::ExceptionDto),
    Status403(models::AuthorizationExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_tasks`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryTasksError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_tasks_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryTasksCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`resolve`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum ResolveError {
    Status400(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`set_assignee`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum SetAssigneeError {
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`submit`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum SubmitError {
    Status400(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`unclaim`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum UnclaimError {
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`update_task`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum UpdateTaskError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Claims a task for a specific user.  **Note:** The difference with the [Set Assignee](#tag/Task/operation/setAssignee) method is that here a check is performed to see if the task already has a user assigned to it.
pub async fn claim(configuration: &configuration::Configuration, id: &str, user_id_dto: Option<models::UserIdDto>) -> Result<(), Error<ClaimError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_user_id_dto = user_id_dto;

    let uri_str = format!("{}/task/{id}/claim", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_user_id_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<ClaimError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Completes a task and updates process variables.
pub async fn complete(configuration: &configuration::Configuration, id: &str, complete_task_dto: Option<models::CompleteTaskDto>) -> Result<Option<std::collections::HashMap<String, models::VariableValueDto>>, Error<CompleteError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_complete_task_dto = complete_task_dto;

    let uri_str = format!("{}/task/{id}/complete", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_complete_task_dto);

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
        let content = resp.text().await?;
        if status == reqwest::StatusCode::NO_CONTENT {
            return Ok(None);
        }
        match content_type {
            ContentType::Json => serde_json::from_str(&content).map_err(|e| Error::unreadable(status, &url, &content, e)).map(Some),
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<CompleteError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Creates a new task.
pub async fn create_task(configuration: &configuration::Configuration, task_dto: Option<models::TaskDto>) -> Result<(), Error<CreateTaskError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_body_task_dto = task_dto;

    let uri_str = format!("{}/task/create", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_task_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<CreateTaskError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Delegates a task to another user.
pub async fn delegate_task(configuration: &configuration::Configuration, id: &str, user_id_dto: Option<models::UserIdDto>) -> Result<(), Error<DelegateTaskError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_user_id_dto = user_id_dto;

    let uri_str = format!("{}/task/{id}/delegate", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_user_id_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<DelegateTaskError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Removes a task by id.
pub async fn delete_task(configuration: &configuration::Configuration, id: &str) -> Result<(), Error<DeleteTaskError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/task/{id}", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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
        let entity: Option<DeleteTaskError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the deployed form that is referenced from a given task. For further information please refer to the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#embedded-task-forms).
pub async fn get_deployed_form(configuration: &configuration::Configuration, id: &str) -> Result<String, Error<GetDeployedFormError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/task/{id}/deployed-form", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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

    if !status.is_client_error() && !status.is_server_error() {
        Ok(resp.text().await?)
    } else {
        let content = resp.text().await?;
        let entity: Option<GetDeployedFormError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the form key for a task. The form key corresponds to the `FormData#formKey` property in the engine. This key can be used to do task-specific form rendering in client applications. Additionally, the context path of the containing process application is returned.
pub async fn get_form(configuration: &configuration::Configuration, id: &str) -> Result<models::FormDto, Error<GetFormError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/task/{id}/form", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::FormDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::FormDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetFormError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the form variables for a task. The form variables take form data specified on the task into account. If form fields are defined, the variable types and default values of the form fields are taken into account.
pub async fn get_form_variables(configuration: &configuration::Configuration, id: &str, variable_names: Option<&str>, deserialize_values: Option<bool>) -> Result<std::collections::HashMap<String, models::VariableValueDto>, Error<GetFormVariablesError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_query_variable_names = variable_names;
    let p_query_deserialize_values = deserialize_values;

    let uri_str = format!("{}/task/{id}/form-variables", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_variable_names {
        req_builder = req_builder.query(&[("variableNames", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_deserialize_values {
        req_builder = req_builder.query(&[("deserializeValues", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetFormVariablesError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the rendered form for a task. This method can be used to get the HTML rendering of a [Generated Task Form](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#generated-task-forms).
pub async fn get_rendered_form(configuration: &configuration::Configuration, id: &str) -> Result<String, Error<GetRenderedFormError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/task/{id}/rendered-form", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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

    if !status.is_client_error() && !status.is_server_error() {
        Ok(resp.text().await?)
    } else {
        let content = resp.text().await?;
        let entity: Option<GetRenderedFormError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves a task by id.
pub async fn get_task(configuration: &configuration::Configuration, id: &str) -> Result<models::TaskWithAttachmentAndCommentDto, Error<GetTaskError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/task/{id}", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::TaskWithAttachmentAndCommentDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::TaskWithAttachmentAndCommentDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetTaskError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the number of tasks for each candidate group.
pub async fn get_task_count_by_candidate_group(configuration: &configuration::Configuration, ) -> Result<Vec<models::TaskCountByCandidateGroupResultDto>, Error<GetTaskCountByCandidateGroupError>> {

    let uri_str = format!("{}/task/report/candidate-group-count", configuration.base_path.trim_end_matches('/'));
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::TaskCountByCandidateGroupResultDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::TaskCountByCandidateGroupResultDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetTaskCountByCandidateGroupError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for tasks that fulfill a given filter. The size of the result set can be retrieved by using the Get Task Count method.  **Security Consideration:** There are several query parameters (such as assigneeExpression) for specifying an EL expression. These are disabled by default to prevent remote code execution. See the section on [security considerations](https://docs.operaton.org/docs/documentation/user-guide/process-engine/securing-custom-code/) for custom code in the user guide for details.
pub async fn get_tasks(configuration: &configuration::Configuration, task_id: Option<&str>, task_id_in: Option<&str>, process_instance_id: Option<&str>, process_instance_id_in: Option<&str>, process_instance_business_key: Option<&str>, process_instance_business_key_expression: Option<&str>, process_instance_business_key_in: Option<&str>, process_instance_business_key_like: Option<&str>, process_instance_business_key_like_expression: Option<&str>, process_definition_id: Option<&str>, process_definition_key: Option<&str>, process_definition_key_in: Option<&str>, process_definition_name: Option<&str>, process_definition_name_like: Option<&str>, execution_id: Option<&str>, case_instance_id: Option<&str>, case_instance_business_key: Option<&str>, case_instance_business_key_like: Option<&str>, case_definition_id: Option<&str>, case_definition_key: Option<&str>, case_definition_name: Option<&str>, case_definition_name_like: Option<&str>, case_execution_id: Option<&str>, activity_instance_id_in: Option<&str>, tenant_id_in: Option<&str>, without_tenant_id: Option<bool>, assignee: Option<&str>, assignee_expression: Option<&str>, assignee_like: Option<&str>, assignee_like_expression: Option<&str>, assignee_in: Option<&str>, assignee_not_in: Option<&str>, owner: Option<&str>, owner_expression: Option<&str>, candidate_group: Option<&str>, candidate_group_like: Option<&str>, candidate_group_expression: Option<&str>, candidate_user: Option<&str>, candidate_user_expression: Option<&str>, include_assigned_tasks: Option<bool>, involved_user: Option<&str>, involved_user_expression: Option<&str>, assigned: Option<bool>, unassigned: Option<bool>, task_definition_key: Option<&str>, task_definition_key_in: Option<&str>, task_definition_key_not_in: Option<&str>, task_definition_key_like: Option<&str>, name: Option<&str>, name_not_equal: Option<&str>, name_like: Option<&str>, name_not_like: Option<&str>, description: Option<&str>, description_like: Option<&str>, priority: Option<i32>, max_priority: Option<i32>, min_priority: Option<i32>, due_date: Option<&str>, due_date_expression: Option<&str>, due_after: Option<&str>, due_after_expression: Option<&str>, due_before: Option<&str>, due_before_expression: Option<&str>, without_due_date: Option<bool>, follow_up_date: Option<&str>, follow_up_date_expression: Option<&str>, follow_up_after: Option<&str>, follow_up_after_expression: Option<&str>, follow_up_before: Option<&str>, follow_up_before_expression: Option<&str>, follow_up_before_or_not_existent: Option<&str>, follow_up_before_or_not_existent_expression: Option<&str>, created_on: Option<&str>, created_on_expression: Option<&str>, created_after: Option<&str>, created_after_expression: Option<&str>, created_before: Option<&str>, created_before_expression: Option<&str>, updated_after: Option<&str>, updated_after_expression: Option<&str>, delegation_state: Option<&str>, candidate_groups: Option<&str>, candidate_groups_expression: Option<&str>, with_candidate_groups: Option<bool>, without_candidate_groups: Option<bool>, with_candidate_users: Option<bool>, without_candidate_users: Option<bool>, active: Option<bool>, suspended: Option<bool>, task_variables: Option<&str>, process_variables: Option<&str>, case_instance_variables: Option<&str>, variable_names_ignore_case: Option<bool>, variable_values_ignore_case: Option<bool>, parent_task_id: Option<&str>, with_comment_attachment_info: Option<bool>, with_task_variables_in_return: Option<bool>, with_task_local_variables_in_return: Option<bool>, sort_by: Option<&str>, sort_order: Option<&str>, first_result: Option<i32>, max_results: Option<i32>) -> Result<Vec<models::TaskWithAttachmentAndCommentDto>, Error<GetTasksError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_task_id = task_id;
    let p_query_task_id_in = task_id_in;
    let p_query_process_instance_id = process_instance_id;
    let p_query_process_instance_id_in = process_instance_id_in;
    let p_query_process_instance_business_key = process_instance_business_key;
    let p_query_process_instance_business_key_expression = process_instance_business_key_expression;
    let p_query_process_instance_business_key_in = process_instance_business_key_in;
    let p_query_process_instance_business_key_like = process_instance_business_key_like;
    let p_query_process_instance_business_key_like_expression = process_instance_business_key_like_expression;
    let p_query_process_definition_id = process_definition_id;
    let p_query_process_definition_key = process_definition_key;
    let p_query_process_definition_key_in = process_definition_key_in;
    let p_query_process_definition_name = process_definition_name;
    let p_query_process_definition_name_like = process_definition_name_like;
    let p_query_execution_id = execution_id;
    let p_query_case_instance_id = case_instance_id;
    let p_query_case_instance_business_key = case_instance_business_key;
    let p_query_case_instance_business_key_like = case_instance_business_key_like;
    let p_query_case_definition_id = case_definition_id;
    let p_query_case_definition_key = case_definition_key;
    let p_query_case_definition_name = case_definition_name;
    let p_query_case_definition_name_like = case_definition_name_like;
    let p_query_case_execution_id = case_execution_id;
    let p_query_activity_instance_id_in = activity_instance_id_in;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_without_tenant_id = without_tenant_id;
    let p_query_assignee = assignee;
    let p_query_assignee_expression = assignee_expression;
    let p_query_assignee_like = assignee_like;
    let p_query_assignee_like_expression = assignee_like_expression;
    let p_query_assignee_in = assignee_in;
    let p_query_assignee_not_in = assignee_not_in;
    let p_query_owner = owner;
    let p_query_owner_expression = owner_expression;
    let p_query_candidate_group = candidate_group;
    let p_query_candidate_group_like = candidate_group_like;
    let p_query_candidate_group_expression = candidate_group_expression;
    let p_query_candidate_user = candidate_user;
    let p_query_candidate_user_expression = candidate_user_expression;
    let p_query_include_assigned_tasks = include_assigned_tasks;
    let p_query_involved_user = involved_user;
    let p_query_involved_user_expression = involved_user_expression;
    let p_query_assigned = assigned;
    let p_query_unassigned = unassigned;
    let p_query_task_definition_key = task_definition_key;
    let p_query_task_definition_key_in = task_definition_key_in;
    let p_query_task_definition_key_not_in = task_definition_key_not_in;
    let p_query_task_definition_key_like = task_definition_key_like;
    let p_query_name = name;
    let p_query_name_not_equal = name_not_equal;
    let p_query_name_like = name_like;
    let p_query_name_not_like = name_not_like;
    let p_query_description = description;
    let p_query_description_like = description_like;
    let p_query_priority = priority;
    let p_query_max_priority = max_priority;
    let p_query_min_priority = min_priority;
    let p_query_due_date = due_date;
    let p_query_due_date_expression = due_date_expression;
    let p_query_due_after = due_after;
    let p_query_due_after_expression = due_after_expression;
    let p_query_due_before = due_before;
    let p_query_due_before_expression = due_before_expression;
    let p_query_without_due_date = without_due_date;
    let p_query_follow_up_date = follow_up_date;
    let p_query_follow_up_date_expression = follow_up_date_expression;
    let p_query_follow_up_after = follow_up_after;
    let p_query_follow_up_after_expression = follow_up_after_expression;
    let p_query_follow_up_before = follow_up_before;
    let p_query_follow_up_before_expression = follow_up_before_expression;
    let p_query_follow_up_before_or_not_existent = follow_up_before_or_not_existent;
    let p_query_follow_up_before_or_not_existent_expression = follow_up_before_or_not_existent_expression;
    let p_query_created_on = created_on;
    let p_query_created_on_expression = created_on_expression;
    let p_query_created_after = created_after;
    let p_query_created_after_expression = created_after_expression;
    let p_query_created_before = created_before;
    let p_query_created_before_expression = created_before_expression;
    let p_query_updated_after = updated_after;
    let p_query_updated_after_expression = updated_after_expression;
    let p_query_delegation_state = delegation_state;
    let p_query_candidate_groups = candidate_groups;
    let p_query_candidate_groups_expression = candidate_groups_expression;
    let p_query_with_candidate_groups = with_candidate_groups;
    let p_query_without_candidate_groups = without_candidate_groups;
    let p_query_with_candidate_users = with_candidate_users;
    let p_query_without_candidate_users = without_candidate_users;
    let p_query_active = active;
    let p_query_suspended = suspended;
    let p_query_task_variables = task_variables;
    let p_query_process_variables = process_variables;
    let p_query_case_instance_variables = case_instance_variables;
    let p_query_variable_names_ignore_case = variable_names_ignore_case;
    let p_query_variable_values_ignore_case = variable_values_ignore_case;
    let p_query_parent_task_id = parent_task_id;
    let p_query_with_comment_attachment_info = with_comment_attachment_info;
    let p_query_with_task_variables_in_return = with_task_variables_in_return;
    let p_query_with_task_local_variables_in_return = with_task_local_variables_in_return;
    let p_query_sort_by = sort_by;
    let p_query_sort_order = sort_order;
    let p_query_first_result = first_result;
    let p_query_max_results = max_results;

    let uri_str = format!("{}/task", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_task_id {
        req_builder = req_builder.query(&[("taskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_id_in {
        req_builder = req_builder.query(&[("taskIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_id_in {
        req_builder = req_builder.query(&[("processInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_business_key {
        req_builder = req_builder.query(&[("processInstanceBusinessKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_business_key_expression {
        req_builder = req_builder.query(&[("processInstanceBusinessKeyExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_business_key_in {
        req_builder = req_builder.query(&[("processInstanceBusinessKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_business_key_like {
        req_builder = req_builder.query(&[("processInstanceBusinessKeyLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_business_key_like_expression {
        req_builder = req_builder.query(&[("processInstanceBusinessKeyLikeExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_key_in {
        req_builder = req_builder.query(&[("processDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_name {
        req_builder = req_builder.query(&[("processDefinitionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_name_like {
        req_builder = req_builder.query(&[("processDefinitionNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_instance_id {
        req_builder = req_builder.query(&[("caseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_instance_business_key {
        req_builder = req_builder.query(&[("caseInstanceBusinessKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_instance_business_key_like {
        req_builder = req_builder.query(&[("caseInstanceBusinessKeyLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_definition_id {
        req_builder = req_builder.query(&[("caseDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_definition_key {
        req_builder = req_builder.query(&[("caseDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_definition_name {
        req_builder = req_builder.query(&[("caseDefinitionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_definition_name_like {
        req_builder = req_builder.query(&[("caseDefinitionNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_execution_id {
        req_builder = req_builder.query(&[("caseExecutionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_activity_instance_id_in {
        req_builder = req_builder.query(&[("activityInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_assignee {
        req_builder = req_builder.query(&[("assignee", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_assignee_expression {
        req_builder = req_builder.query(&[("assigneeExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_assignee_like {
        req_builder = req_builder.query(&[("assigneeLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_assignee_like_expression {
        req_builder = req_builder.query(&[("assigneeLikeExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_assignee_in {
        req_builder = req_builder.query(&[("assigneeIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_assignee_not_in {
        req_builder = req_builder.query(&[("assigneeNotIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_owner {
        req_builder = req_builder.query(&[("owner", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_owner_expression {
        req_builder = req_builder.query(&[("ownerExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_candidate_group {
        req_builder = req_builder.query(&[("candidateGroup", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_candidate_group_like {
        req_builder = req_builder.query(&[("candidateGroupLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_candidate_group_expression {
        req_builder = req_builder.query(&[("candidateGroupExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_candidate_user {
        req_builder = req_builder.query(&[("candidateUser", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_candidate_user_expression {
        req_builder = req_builder.query(&[("candidateUserExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_include_assigned_tasks {
        req_builder = req_builder.query(&[("includeAssignedTasks", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_involved_user {
        req_builder = req_builder.query(&[("involvedUser", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_involved_user_expression {
        req_builder = req_builder.query(&[("involvedUserExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_assigned {
        req_builder = req_builder.query(&[("assigned", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_unassigned {
        req_builder = req_builder.query(&[("unassigned", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_definition_key {
        req_builder = req_builder.query(&[("taskDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_definition_key_in {
        req_builder = req_builder.query(&[("taskDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_definition_key_not_in {
        req_builder = req_builder.query(&[("taskDefinitionKeyNotIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_definition_key_like {
        req_builder = req_builder.query(&[("taskDefinitionKeyLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_name {
        req_builder = req_builder.query(&[("name", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_name_not_equal {
        req_builder = req_builder.query(&[("nameNotEqual", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_name_like {
        req_builder = req_builder.query(&[("nameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_name_not_like {
        req_builder = req_builder.query(&[("nameNotLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_description {
        req_builder = req_builder.query(&[("description", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_description_like {
        req_builder = req_builder.query(&[("descriptionLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_priority {
        req_builder = req_builder.query(&[("priority", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_max_priority {
        req_builder = req_builder.query(&[("maxPriority", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_min_priority {
        req_builder = req_builder.query(&[("minPriority", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_due_date {
        req_builder = req_builder.query(&[("dueDate", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_due_date_expression {
        req_builder = req_builder.query(&[("dueDateExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_due_after {
        req_builder = req_builder.query(&[("dueAfter", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_due_after_expression {
        req_builder = req_builder.query(&[("dueAfterExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_due_before {
        req_builder = req_builder.query(&[("dueBefore", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_due_before_expression {
        req_builder = req_builder.query(&[("dueBeforeExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_due_date {
        req_builder = req_builder.query(&[("withoutDueDate", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_follow_up_date {
        req_builder = req_builder.query(&[("followUpDate", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_follow_up_date_expression {
        req_builder = req_builder.query(&[("followUpDateExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_follow_up_after {
        req_builder = req_builder.query(&[("followUpAfter", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_follow_up_after_expression {
        req_builder = req_builder.query(&[("followUpAfterExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_follow_up_before {
        req_builder = req_builder.query(&[("followUpBefore", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_follow_up_before_expression {
        req_builder = req_builder.query(&[("followUpBeforeExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_follow_up_before_or_not_existent {
        req_builder = req_builder.query(&[("followUpBeforeOrNotExistent", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_follow_up_before_or_not_existent_expression {
        req_builder = req_builder.query(&[("followUpBeforeOrNotExistentExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_created_on {
        req_builder = req_builder.query(&[("createdOn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_created_on_expression {
        req_builder = req_builder.query(&[("createdOnExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_created_after {
        req_builder = req_builder.query(&[("createdAfter", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_created_after_expression {
        req_builder = req_builder.query(&[("createdAfterExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_created_before {
        req_builder = req_builder.query(&[("createdBefore", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_created_before_expression {
        req_builder = req_builder.query(&[("createdBeforeExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_updated_after {
        req_builder = req_builder.query(&[("updatedAfter", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_updated_after_expression {
        req_builder = req_builder.query(&[("updatedAfterExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_delegation_state {
        req_builder = req_builder.query(&[("delegationState", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_candidate_groups {
        req_builder = req_builder.query(&[("candidateGroups", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_candidate_groups_expression {
        req_builder = req_builder.query(&[("candidateGroupsExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_with_candidate_groups {
        req_builder = req_builder.query(&[("withCandidateGroups", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_candidate_groups {
        req_builder = req_builder.query(&[("withoutCandidateGroups", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_with_candidate_users {
        req_builder = req_builder.query(&[("withCandidateUsers", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_candidate_users {
        req_builder = req_builder.query(&[("withoutCandidateUsers", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_active {
        req_builder = req_builder.query(&[("active", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_suspended {
        req_builder = req_builder.query(&[("suspended", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_variables {
        req_builder = req_builder.query(&[("taskVariables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_variables {
        req_builder = req_builder.query(&[("processVariables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_instance_variables {
        req_builder = req_builder.query(&[("caseInstanceVariables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_names_ignore_case {
        req_builder = req_builder.query(&[("variableNamesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_values_ignore_case {
        req_builder = req_builder.query(&[("variableValuesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_parent_task_id {
        req_builder = req_builder.query(&[("parentTaskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_with_comment_attachment_info {
        req_builder = req_builder.query(&[("withCommentAttachmentInfo", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_with_task_variables_in_return {
        req_builder = req_builder.query(&[("withTaskVariablesInReturn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_with_task_local_variables_in_return {
        req_builder = req_builder.query(&[("withTaskLocalVariablesInReturn", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::TaskWithAttachmentAndCommentDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::TaskWithAttachmentAndCommentDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetTasksError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the number of tasks that fulfill a provided filter. Corresponds to the size of the result set when using the [Get Tasks](#tag/Task/operation/getTasks) method.  **Security Consideration:** There are several query parameters (such as assigneeExpression) for specifying an EL expression. These are disabled by default to prevent remote code execution. See the section on [security considerations](https://docs.operaton.org/docs/documentation/user-guide/process-engine/securing-custom-code/) for custom code in the user guide for details.
pub async fn get_tasks_count(configuration: &configuration::Configuration, task_id: Option<&str>, task_id_in: Option<&str>, process_instance_id: Option<&str>, process_instance_id_in: Option<&str>, process_instance_business_key: Option<&str>, process_instance_business_key_expression: Option<&str>, process_instance_business_key_in: Option<&str>, process_instance_business_key_like: Option<&str>, process_instance_business_key_like_expression: Option<&str>, process_definition_id: Option<&str>, process_definition_key: Option<&str>, process_definition_key_in: Option<&str>, process_definition_name: Option<&str>, process_definition_name_like: Option<&str>, execution_id: Option<&str>, case_instance_id: Option<&str>, case_instance_business_key: Option<&str>, case_instance_business_key_like: Option<&str>, case_definition_id: Option<&str>, case_definition_key: Option<&str>, case_definition_name: Option<&str>, case_definition_name_like: Option<&str>, case_execution_id: Option<&str>, activity_instance_id_in: Option<&str>, tenant_id_in: Option<&str>, without_tenant_id: Option<bool>, assignee: Option<&str>, assignee_expression: Option<&str>, assignee_like: Option<&str>, assignee_like_expression: Option<&str>, assignee_in: Option<&str>, assignee_not_in: Option<&str>, owner: Option<&str>, owner_expression: Option<&str>, candidate_group: Option<&str>, candidate_group_like: Option<&str>, candidate_group_expression: Option<&str>, candidate_user: Option<&str>, candidate_user_expression: Option<&str>, include_assigned_tasks: Option<bool>, involved_user: Option<&str>, involved_user_expression: Option<&str>, assigned: Option<bool>, unassigned: Option<bool>, task_definition_key: Option<&str>, task_definition_key_in: Option<&str>, task_definition_key_not_in: Option<&str>, task_definition_key_like: Option<&str>, name: Option<&str>, name_not_equal: Option<&str>, name_like: Option<&str>, name_not_like: Option<&str>, description: Option<&str>, description_like: Option<&str>, priority: Option<i32>, max_priority: Option<i32>, min_priority: Option<i32>, due_date: Option<&str>, due_date_expression: Option<&str>, due_after: Option<&str>, due_after_expression: Option<&str>, due_before: Option<&str>, due_before_expression: Option<&str>, without_due_date: Option<bool>, follow_up_date: Option<&str>, follow_up_date_expression: Option<&str>, follow_up_after: Option<&str>, follow_up_after_expression: Option<&str>, follow_up_before: Option<&str>, follow_up_before_expression: Option<&str>, follow_up_before_or_not_existent: Option<&str>, follow_up_before_or_not_existent_expression: Option<&str>, created_on: Option<&str>, created_on_expression: Option<&str>, created_after: Option<&str>, created_after_expression: Option<&str>, created_before: Option<&str>, created_before_expression: Option<&str>, updated_after: Option<&str>, updated_after_expression: Option<&str>, delegation_state: Option<&str>, candidate_groups: Option<&str>, candidate_groups_expression: Option<&str>, with_candidate_groups: Option<bool>, without_candidate_groups: Option<bool>, with_candidate_users: Option<bool>, without_candidate_users: Option<bool>, active: Option<bool>, suspended: Option<bool>, task_variables: Option<&str>, process_variables: Option<&str>, case_instance_variables: Option<&str>, variable_names_ignore_case: Option<bool>, variable_values_ignore_case: Option<bool>, parent_task_id: Option<&str>, with_comment_attachment_info: Option<bool>, with_task_variables_in_return: Option<bool>, with_task_local_variables_in_return: Option<bool>) -> Result<models::CountResultDto, Error<GetTasksCountError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_task_id = task_id;
    let p_query_task_id_in = task_id_in;
    let p_query_process_instance_id = process_instance_id;
    let p_query_process_instance_id_in = process_instance_id_in;
    let p_query_process_instance_business_key = process_instance_business_key;
    let p_query_process_instance_business_key_expression = process_instance_business_key_expression;
    let p_query_process_instance_business_key_in = process_instance_business_key_in;
    let p_query_process_instance_business_key_like = process_instance_business_key_like;
    let p_query_process_instance_business_key_like_expression = process_instance_business_key_like_expression;
    let p_query_process_definition_id = process_definition_id;
    let p_query_process_definition_key = process_definition_key;
    let p_query_process_definition_key_in = process_definition_key_in;
    let p_query_process_definition_name = process_definition_name;
    let p_query_process_definition_name_like = process_definition_name_like;
    let p_query_execution_id = execution_id;
    let p_query_case_instance_id = case_instance_id;
    let p_query_case_instance_business_key = case_instance_business_key;
    let p_query_case_instance_business_key_like = case_instance_business_key_like;
    let p_query_case_definition_id = case_definition_id;
    let p_query_case_definition_key = case_definition_key;
    let p_query_case_definition_name = case_definition_name;
    let p_query_case_definition_name_like = case_definition_name_like;
    let p_query_case_execution_id = case_execution_id;
    let p_query_activity_instance_id_in = activity_instance_id_in;
    let p_query_tenant_id_in = tenant_id_in;
    let p_query_without_tenant_id = without_tenant_id;
    let p_query_assignee = assignee;
    let p_query_assignee_expression = assignee_expression;
    let p_query_assignee_like = assignee_like;
    let p_query_assignee_like_expression = assignee_like_expression;
    let p_query_assignee_in = assignee_in;
    let p_query_assignee_not_in = assignee_not_in;
    let p_query_owner = owner;
    let p_query_owner_expression = owner_expression;
    let p_query_candidate_group = candidate_group;
    let p_query_candidate_group_like = candidate_group_like;
    let p_query_candidate_group_expression = candidate_group_expression;
    let p_query_candidate_user = candidate_user;
    let p_query_candidate_user_expression = candidate_user_expression;
    let p_query_include_assigned_tasks = include_assigned_tasks;
    let p_query_involved_user = involved_user;
    let p_query_involved_user_expression = involved_user_expression;
    let p_query_assigned = assigned;
    let p_query_unassigned = unassigned;
    let p_query_task_definition_key = task_definition_key;
    let p_query_task_definition_key_in = task_definition_key_in;
    let p_query_task_definition_key_not_in = task_definition_key_not_in;
    let p_query_task_definition_key_like = task_definition_key_like;
    let p_query_name = name;
    let p_query_name_not_equal = name_not_equal;
    let p_query_name_like = name_like;
    let p_query_name_not_like = name_not_like;
    let p_query_description = description;
    let p_query_description_like = description_like;
    let p_query_priority = priority;
    let p_query_max_priority = max_priority;
    let p_query_min_priority = min_priority;
    let p_query_due_date = due_date;
    let p_query_due_date_expression = due_date_expression;
    let p_query_due_after = due_after;
    let p_query_due_after_expression = due_after_expression;
    let p_query_due_before = due_before;
    let p_query_due_before_expression = due_before_expression;
    let p_query_without_due_date = without_due_date;
    let p_query_follow_up_date = follow_up_date;
    let p_query_follow_up_date_expression = follow_up_date_expression;
    let p_query_follow_up_after = follow_up_after;
    let p_query_follow_up_after_expression = follow_up_after_expression;
    let p_query_follow_up_before = follow_up_before;
    let p_query_follow_up_before_expression = follow_up_before_expression;
    let p_query_follow_up_before_or_not_existent = follow_up_before_or_not_existent;
    let p_query_follow_up_before_or_not_existent_expression = follow_up_before_or_not_existent_expression;
    let p_query_created_on = created_on;
    let p_query_created_on_expression = created_on_expression;
    let p_query_created_after = created_after;
    let p_query_created_after_expression = created_after_expression;
    let p_query_created_before = created_before;
    let p_query_created_before_expression = created_before_expression;
    let p_query_updated_after = updated_after;
    let p_query_updated_after_expression = updated_after_expression;
    let p_query_delegation_state = delegation_state;
    let p_query_candidate_groups = candidate_groups;
    let p_query_candidate_groups_expression = candidate_groups_expression;
    let p_query_with_candidate_groups = with_candidate_groups;
    let p_query_without_candidate_groups = without_candidate_groups;
    let p_query_with_candidate_users = with_candidate_users;
    let p_query_without_candidate_users = without_candidate_users;
    let p_query_active = active;
    let p_query_suspended = suspended;
    let p_query_task_variables = task_variables;
    let p_query_process_variables = process_variables;
    let p_query_case_instance_variables = case_instance_variables;
    let p_query_variable_names_ignore_case = variable_names_ignore_case;
    let p_query_variable_values_ignore_case = variable_values_ignore_case;
    let p_query_parent_task_id = parent_task_id;
    let p_query_with_comment_attachment_info = with_comment_attachment_info;
    let p_query_with_task_variables_in_return = with_task_variables_in_return;
    let p_query_with_task_local_variables_in_return = with_task_local_variables_in_return;

    let uri_str = format!("{}/task/count", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_task_id {
        req_builder = req_builder.query(&[("taskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_id_in {
        req_builder = req_builder.query(&[("taskIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_id_in {
        req_builder = req_builder.query(&[("processInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_business_key {
        req_builder = req_builder.query(&[("processInstanceBusinessKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_business_key_expression {
        req_builder = req_builder.query(&[("processInstanceBusinessKeyExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_business_key_in {
        req_builder = req_builder.query(&[("processInstanceBusinessKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_business_key_like {
        req_builder = req_builder.query(&[("processInstanceBusinessKeyLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_instance_business_key_like_expression {
        req_builder = req_builder.query(&[("processInstanceBusinessKeyLikeExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_key_in {
        req_builder = req_builder.query(&[("processDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_name {
        req_builder = req_builder.query(&[("processDefinitionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_definition_name_like {
        req_builder = req_builder.query(&[("processDefinitionNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_instance_id {
        req_builder = req_builder.query(&[("caseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_instance_business_key {
        req_builder = req_builder.query(&[("caseInstanceBusinessKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_instance_business_key_like {
        req_builder = req_builder.query(&[("caseInstanceBusinessKeyLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_definition_id {
        req_builder = req_builder.query(&[("caseDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_definition_key {
        req_builder = req_builder.query(&[("caseDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_definition_name {
        req_builder = req_builder.query(&[("caseDefinitionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_definition_name_like {
        req_builder = req_builder.query(&[("caseDefinitionNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_execution_id {
        req_builder = req_builder.query(&[("caseExecutionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_activity_instance_id_in {
        req_builder = req_builder.query(&[("activityInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_assignee {
        req_builder = req_builder.query(&[("assignee", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_assignee_expression {
        req_builder = req_builder.query(&[("assigneeExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_assignee_like {
        req_builder = req_builder.query(&[("assigneeLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_assignee_like_expression {
        req_builder = req_builder.query(&[("assigneeLikeExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_assignee_in {
        req_builder = req_builder.query(&[("assigneeIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_assignee_not_in {
        req_builder = req_builder.query(&[("assigneeNotIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_owner {
        req_builder = req_builder.query(&[("owner", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_owner_expression {
        req_builder = req_builder.query(&[("ownerExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_candidate_group {
        req_builder = req_builder.query(&[("candidateGroup", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_candidate_group_like {
        req_builder = req_builder.query(&[("candidateGroupLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_candidate_group_expression {
        req_builder = req_builder.query(&[("candidateGroupExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_candidate_user {
        req_builder = req_builder.query(&[("candidateUser", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_candidate_user_expression {
        req_builder = req_builder.query(&[("candidateUserExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_include_assigned_tasks {
        req_builder = req_builder.query(&[("includeAssignedTasks", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_involved_user {
        req_builder = req_builder.query(&[("involvedUser", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_involved_user_expression {
        req_builder = req_builder.query(&[("involvedUserExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_assigned {
        req_builder = req_builder.query(&[("assigned", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_unassigned {
        req_builder = req_builder.query(&[("unassigned", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_definition_key {
        req_builder = req_builder.query(&[("taskDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_definition_key_in {
        req_builder = req_builder.query(&[("taskDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_definition_key_not_in {
        req_builder = req_builder.query(&[("taskDefinitionKeyNotIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_definition_key_like {
        req_builder = req_builder.query(&[("taskDefinitionKeyLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_name {
        req_builder = req_builder.query(&[("name", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_name_not_equal {
        req_builder = req_builder.query(&[("nameNotEqual", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_name_like {
        req_builder = req_builder.query(&[("nameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_name_not_like {
        req_builder = req_builder.query(&[("nameNotLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_description {
        req_builder = req_builder.query(&[("description", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_description_like {
        req_builder = req_builder.query(&[("descriptionLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_priority {
        req_builder = req_builder.query(&[("priority", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_max_priority {
        req_builder = req_builder.query(&[("maxPriority", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_min_priority {
        req_builder = req_builder.query(&[("minPriority", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_due_date {
        req_builder = req_builder.query(&[("dueDate", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_due_date_expression {
        req_builder = req_builder.query(&[("dueDateExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_due_after {
        req_builder = req_builder.query(&[("dueAfter", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_due_after_expression {
        req_builder = req_builder.query(&[("dueAfterExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_due_before {
        req_builder = req_builder.query(&[("dueBefore", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_due_before_expression {
        req_builder = req_builder.query(&[("dueBeforeExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_due_date {
        req_builder = req_builder.query(&[("withoutDueDate", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_follow_up_date {
        req_builder = req_builder.query(&[("followUpDate", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_follow_up_date_expression {
        req_builder = req_builder.query(&[("followUpDateExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_follow_up_after {
        req_builder = req_builder.query(&[("followUpAfter", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_follow_up_after_expression {
        req_builder = req_builder.query(&[("followUpAfterExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_follow_up_before {
        req_builder = req_builder.query(&[("followUpBefore", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_follow_up_before_expression {
        req_builder = req_builder.query(&[("followUpBeforeExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_follow_up_before_or_not_existent {
        req_builder = req_builder.query(&[("followUpBeforeOrNotExistent", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_follow_up_before_or_not_existent_expression {
        req_builder = req_builder.query(&[("followUpBeforeOrNotExistentExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_created_on {
        req_builder = req_builder.query(&[("createdOn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_created_on_expression {
        req_builder = req_builder.query(&[("createdOnExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_created_after {
        req_builder = req_builder.query(&[("createdAfter", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_created_after_expression {
        req_builder = req_builder.query(&[("createdAfterExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_created_before {
        req_builder = req_builder.query(&[("createdBefore", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_created_before_expression {
        req_builder = req_builder.query(&[("createdBeforeExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_updated_after {
        req_builder = req_builder.query(&[("updatedAfter", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_updated_after_expression {
        req_builder = req_builder.query(&[("updatedAfterExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_delegation_state {
        req_builder = req_builder.query(&[("delegationState", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_candidate_groups {
        req_builder = req_builder.query(&[("candidateGroups", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_candidate_groups_expression {
        req_builder = req_builder.query(&[("candidateGroupsExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_with_candidate_groups {
        req_builder = req_builder.query(&[("withCandidateGroups", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_candidate_groups {
        req_builder = req_builder.query(&[("withoutCandidateGroups", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_with_candidate_users {
        req_builder = req_builder.query(&[("withCandidateUsers", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_without_candidate_users {
        req_builder = req_builder.query(&[("withoutCandidateUsers", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_active {
        req_builder = req_builder.query(&[("active", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_suspended {
        req_builder = req_builder.query(&[("suspended", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_task_variables {
        req_builder = req_builder.query(&[("taskVariables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_process_variables {
        req_builder = req_builder.query(&[("processVariables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_case_instance_variables {
        req_builder = req_builder.query(&[("caseInstanceVariables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_names_ignore_case {
        req_builder = req_builder.query(&[("variableNamesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_variable_values_ignore_case {
        req_builder = req_builder.query(&[("variableValuesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_parent_task_id {
        req_builder = req_builder.query(&[("parentTaskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_with_comment_attachment_info {
        req_builder = req_builder.query(&[("withCommentAttachmentInfo", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_with_task_variables_in_return {
        req_builder = req_builder.query(&[("withTaskVariablesInReturn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_with_task_local_variables_in_return {
        req_builder = req_builder.query(&[("withTaskLocalVariablesInReturn", &param_value.to_string())]);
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
        let entity: Option<GetTasksCountError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Reports a business error in the context of a running task by id. The error code must be specified to identify the BPMN error handler. See the documentation for [Reporting Bpmn Error](https://docs.operaton.org/docs/documentation/reference/bpmn20/tasks/user-task/#reporting-bpmn-error) in User Tasks.
pub async fn handle_bpmn_error(configuration: &configuration::Configuration, id: &str, task_bpmn_error_dto: Option<models::TaskBpmnErrorDto>) -> Result<(), Error<HandleBpmnErrorError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_task_bpmn_error_dto = task_bpmn_error_dto;

    let uri_str = format!("{}/task/{id}/bpmnError", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_task_bpmn_error_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<HandleBpmnErrorError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Reports an escalation in the context of a running task by id. The escalation code must be specified to identify the escalation handler. See the documentation for [Reporting Bpmn Escalation](https://docs.operaton.org/docs/documentation/reference/bpmn20/tasks/user-task/#reporting-bpmn-escalation) in User Tasks.
pub async fn handle_escalation(configuration: &configuration::Configuration, id: &str, task_escalation_dto: Option<models::TaskEscalationDto>) -> Result<(), Error<HandleEscalationError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_task_escalation_dto = task_escalation_dto;

    let uri_str = format!("{}/task/{id}/bpmnEscalation", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_task_escalation_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<HandleEscalationError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for tasks that fulfill a given filter. This method is slightly more powerful than the [Get Tasks](#tag/Task/operation/getTasks) method because it allows filtering by multiple process or task variables of types `String`, `Number` or `Boolean`. The size of the result set can be retrieved by using the [Get Task Count (POST)](#tag/Task/operation/queryTasksCount) method.  **Security Consideration**: There are several parameters (such as `assigneeExpression`) for specifying an EL expression. These are disabled by default to prevent remote code execution. See the section on [security considerations for custom code](https://docs.operaton.org/docs/documentation/user-guide/process-engine/securing-custom-code/) in the user guide for details.
pub async fn query_tasks(configuration: &configuration::Configuration, first_result: Option<i32>, max_results: Option<i32>, task_query_dto: Option<models::TaskQueryDto>) -> Result<Vec<models::TaskWithAttachmentAndCommentDto>, Error<QueryTasksError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_first_result = first_result;
    let p_query_max_results = max_results;
    let p_body_task_query_dto = task_query_dto;

    let uri_str = format!("{}/task", configuration.base_path.trim_end_matches('/'));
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
    req_builder = req_builder.json(&p_body_task_query_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::TaskWithAttachmentAndCommentDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::TaskWithAttachmentAndCommentDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<QueryTasksError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves the number of tasks that fulfill the given filter. Corresponds to the size of the result set of the [Get Tasks (POST)](#tag/Task/operation/queryTasks) method and takes the same parameters.  **Security Consideration**: There are several parameters (such as `assigneeExpression`) for specifying an EL expression. These are disabled by default to prevent remote code execution. See the section on [security considerations for custom code](https://docs.operaton.org/docs/documentation/user-guide/process-engine/securing-custom-code/) in the user guide for details.
pub async fn query_tasks_count(configuration: &configuration::Configuration, task_query_dto: Option<models::TaskQueryDto>) -> Result<models::CountResultDto, Error<QueryTasksCountError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_body_task_query_dto = task_query_dto;

    let uri_str = format!("{}/task/count", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_task_query_dto);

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
        let entity: Option<QueryTasksCountError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Resolves a task and updates execution variables.  Resolving a task marks that the assignee is done with the task delegated to them, and that it can be sent back to the owner. Can only be executed when the task has been delegated. The assignee will be set to the owner, who performed the delegation.
pub async fn resolve(configuration: &configuration::Configuration, id: &str, complete_task_dto: Option<models::CompleteTaskDto>) -> Result<(), Error<ResolveError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_complete_task_dto = complete_task_dto;

    let uri_str = format!("{}/task/{id}/resolve", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_complete_task_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<ResolveError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Changes the assignee of a task to a specific user.  **Note:** The difference with the [Claim Task](#tag/Task/operation/claim) method is that this method does not check if the task already has a user assigned to it.
pub async fn set_assignee(configuration: &configuration::Configuration, id: &str, user_id_dto: Option<models::UserIdDto>) -> Result<(), Error<SetAssigneeError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_user_id_dto = user_id_dto;

    let uri_str = format!("{}/task/{id}/assignee", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_user_id_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<SetAssigneeError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Completes a task and updates process variables using a form submit. There are two difference between this method and the `complete` method:  * If the task is in state `PENDING` - i.e., has been delegated before, it is not completed but resolved. Otherwise it will be completed. * If the task has Form Field Metadata defined, the process engine will perform backend validation for any form fields which have validators defined. See the [Generated Task Forms](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#generated-task-forms) section of the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/) for more information.
pub async fn submit(configuration: &configuration::Configuration, id: &str, complete_task_dto: Option<models::CompleteTaskDto>) -> Result<Option<std::collections::HashMap<String, models::VariableValueDto>>, Error<SubmitError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_complete_task_dto = complete_task_dto;

    let uri_str = format!("{}/task/{id}/submit-form", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_complete_task_dto);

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
        let content = resp.text().await?;
        if status == reqwest::StatusCode::NO_CONTENT {
            return Ok(None);
        }
        match content_type {
            ContentType::Json => serde_json::from_str(&content).map_err(|e| Error::unreadable(status, &url, &content, e)).map(Some),
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<SubmitError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Resets a task's assignee. If successful, the task is not assigned to a user.
pub async fn unclaim(configuration: &configuration::Configuration, id: &str) -> Result<(), Error<UnclaimError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/task/{id}/unclaim", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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
        let entity: Option<UnclaimError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Updates a task.
pub async fn update_task(configuration: &configuration::Configuration, id: &str, task_dto: Option<models::TaskDto>) -> Result<(), Error<UpdateTaskError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_task_dto = task_dto;

    let uri_str = format!("{}/task/{id}", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_task_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<UpdateTaskError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

