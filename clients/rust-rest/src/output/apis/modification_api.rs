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


/// struct for typed errors of method [`execute_modification`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum ExecuteModificationError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`execute_modification_async`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum ExecuteModificationAsyncError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Executes a modification synchronously for multiple process instances. To modify a single process instance, use the [Modify Process Instance Execution State](#tag/Process-Instance/operation/modifyProcessInstance) method. To execute a modification asynchronously, use the [Execute Modification Async (Batch)](#tag/Modification/operation/executeModificationAsync) method.  For more information about the difference between synchronous and asynchronous execution of a modification, please refer to the related section of the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/process-instance-migration/#executing-a-migration-plan).
pub async fn execute_modification(configuration: &configuration::Configuration, modification_dto: Option<models::ModificationDto>) -> Result<(), Error<ExecuteModificationError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_body_modification_dto = modification_dto;

    let uri_str = format!("{}/modification/execute", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_modification_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<ExecuteModificationError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Executes a modification asynchronously for multiple process instances. To execute a modification synchronously, use the [Execute Modification](#tag/Modification/operation/executeModification) method.  For more information about the difference between synchronous and asynchronous execution of a modification, please refer to the related section of the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/process-instance-migration/#executing-a-migration-plan).
pub async fn execute_modification_async(configuration: &configuration::Configuration, modification_dto: Option<models::ModificationDto>) -> Result<models::BatchDto, Error<ExecuteModificationAsyncError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_body_modification_dto = modification_dto;

    let uri_str = format!("{}/modification/executeAsync", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_modification_dto);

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
        let entity: Option<ExecuteModificationAsyncError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

