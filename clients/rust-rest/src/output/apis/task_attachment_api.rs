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

/// struct for passing parameters to the method [`add_attachment`]
#[derive(Clone, Debug)]
pub struct AddAttachmentParams {
    /// The id of the task to add the attachment to.
    pub id: String,
    /// The name of the attachment.
    pub attachment_name: Option<String>,
    /// The description of the attachment.
    pub attachment_description: Option<String>,
    /// The type of the attachment.
    pub attachment_type: Option<String>,
    /// The url to the remote content of the attachment.
    pub url: Option<String>,
    /// The content of the attachment.
    pub content: Option<crate::upload::Upload>
}

impl AddAttachmentParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, attachment_name: None, attachment_description: None, attachment_type: None, url: None, content: None }
    }
}

/// struct for passing parameters to the method [`delete_attachment`]
#[derive(Clone, Debug)]
pub struct DeleteAttachmentParams {
    /// The id of the task.
    pub id: String,
    /// The id of the attachment to be removed.
    pub attachment_id: String
}

impl DeleteAttachmentParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String, attachment_id: String) -> Self {
        Self { id, attachment_id }
    }
}

/// struct for passing parameters to the method [`get_attachment`]
#[derive(Clone, Debug)]
pub struct GetAttachmentParams {
    /// The id of the task.
    pub id: String,
    /// The id of the attachment to be retrieved.
    pub attachment_id: String
}

impl GetAttachmentParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String, attachment_id: String) -> Self {
        Self { id, attachment_id }
    }
}

/// struct for passing parameters to the method [`get_attachment_data`]
#[derive(Clone, Debug)]
pub struct GetAttachmentDataParams {
    /// The id of the task.
    pub id: String,
    /// The id of the attachment to be retrieved.
    pub attachment_id: String
}

impl GetAttachmentDataParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String, attachment_id: String) -> Self {
        Self { id, attachment_id }
    }
}

/// struct for passing parameters to the method [`get_attachments`]
#[derive(Clone, Debug)]
pub struct GetAttachmentsParams {
    /// The id of the task to retrieve the attachments for.
    pub id: String
}

impl GetAttachmentsParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}


/// struct for typed errors of method [`add_attachment`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum AddAttachmentError {
    Status400(models::ExceptionDto),
    Status403(models::AuthorizationExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`delete_attachment`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum DeleteAttachmentError {
    Status403(models::AuthorizationExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_attachment`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetAttachmentError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_attachment_data`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetAttachmentDataError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_attachments`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetAttachmentsError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Creates an attachment for a task.
pub async fn add_attachment(configuration: &configuration::Configuration, params: AddAttachmentParams) -> Result<models::AttachmentDto, Error<AddAttachmentError>> {

    let uri_str = format!("{}/task/{id}/attachment/create", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    let mut multipart_form = reqwest::multipart::Form::new();
    if let Some(param_value) = params.attachment_name {
        multipart_form = multipart_form.text("attachment-name", param_value.to_string());
    }
    if let Some(param_value) = params.attachment_description {
        multipart_form = multipart_form.text("attachment-description", param_value.to_string());
    }
    if let Some(param_value) = params.attachment_type {
        multipart_form = multipart_form.text("attachment-type", param_value.to_string());
    }
    if let Some(param_value) = params.url {
        multipart_form = multipart_form.text("url", param_value.to_string());
    }
    if let Some(param_value) = params.content {
        multipart_form = multipart_form.part("content", param_value.into_part()?);
    }
    req_builder = req_builder.multipart(multipart_form);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::AttachmentDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::AttachmentDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Removes an attachment from a task by id.
pub async fn delete_attachment(configuration: &configuration::Configuration, params: DeleteAttachmentParams) -> Result<(), Error<DeleteAttachmentError>> {

    let uri_str = format!("{}/task/{id}/attachment/{attachmentId}", configuration.base_path, id=crate::apis::path_segment(&params.id)?, attachmentId=crate::apis::path_segment(&params.attachment_id)?);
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

/// Retrieves a task attachment by task id and attachment id.
pub async fn get_attachment(configuration: &configuration::Configuration, params: GetAttachmentParams) -> Result<models::AttachmentDto, Error<GetAttachmentError>> {

    let uri_str = format!("{}/task/{id}/attachment/{attachmentId}", configuration.base_path, id=crate::apis::path_segment(&params.id)?, attachmentId=crate::apis::path_segment(&params.attachment_id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::AttachmentDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::AttachmentDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the binary content of a task attachment by task id and attachment id.
pub async fn get_attachment_data(configuration: &configuration::Configuration, params: GetAttachmentDataParams) -> Result<reqwest::Response, Error<GetAttachmentDataError>> {

    let uri_str = format!("{}/task/{id}/attachment/{attachmentId}/data", configuration.base_path, id=crate::apis::path_segment(&params.id)?, attachmentId=crate::apis::path_segment(&params.attachment_id)?);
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

/// Gets the attachments for a task.
pub async fn get_attachments(configuration: &configuration::Configuration, params: GetAttachmentsParams) -> Result<Vec<models::AttachmentDto>, Error<GetAttachmentsError>> {

    let uri_str = format!("{}/task/{id}/attachment", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::AttachmentDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::AttachmentDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}


impl crate::error::ErrorEntity for AddAttachmentError {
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

impl crate::error::ErrorEntity for DeleteAttachmentError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            403 => crate::http::parse_model(body).ok().map(Self::Status403),
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetAttachmentError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetAttachmentDataError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetAttachmentsError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}
