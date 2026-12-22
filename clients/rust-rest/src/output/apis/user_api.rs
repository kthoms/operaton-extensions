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


/// struct for typed errors of method [`available_operations`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum AvailableOperationsError {
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`available_user_operations`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum AvailableUserOperationsError {
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`create_user`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum CreateUserError {
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`delete_user`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum DeleteUserError {
    Status403(serde_json::Value),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_user_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetUserCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_user_profile`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetUserProfileError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_users`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetUsersError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`unlock_user`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum UnlockUserError {
    Status403(serde_json::Value),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`update_credentials`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum UpdateCredentialsError {
    Status403(models::ExceptionDto),
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`update_profile`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum UpdateProfileError {
    Status403(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// The `/user` resource supports two custom `OPTIONS` requests, one for the resource as such and one for individual user instances. The `OPTIONS` request allows checking for the set of available operations that the currently authenticated user can perform on the /user resource. If the user can perform an operation or not may depend on various things, including the user's authorizations to interact with this resource and the internal configuration of the process engine. `OPTIONS /user` returns available interactions on the resource.
pub async fn available_operations(configuration: &configuration::Configuration, ) -> Result<models::ResourceOptionsDto, Error<AvailableOperationsError>> {

    let uri_str = format!("{}/user", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::OPTIONS, &uri_str);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ResourceOptionsDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ResourceOptionsDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<AvailableOperationsError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// The `/user` resource supports two custom `OPTIONS` requests, one for the resource as such and one for individual user instances. The `OPTIONS` request allows checking for the set of available operations that the currently authenticated user can perform on the /user resource. If the user can perform an operation or not may depend on various things, including the user's authorizations to interact with this resource and the internal configuration of the process engine. `OPTIONS /user/{id}` returns available interactions on a resource instance.
pub async fn available_user_operations(configuration: &configuration::Configuration, id: &str) -> Result<models::ResourceOptionsDto, Error<AvailableUserOperationsError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/user/{id}", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::OPTIONS, &uri_str);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::ResourceOptionsDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::ResourceOptionsDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<AvailableUserOperationsError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Create a new user.
pub async fn create_user(configuration: &configuration::Configuration, user_dto: Option<models::UserDto>) -> Result<(), Error<CreateUserError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_body_user_dto = user_dto;

    let uri_str = format!("{}/user/create", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_user_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<CreateUserError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Deletes a user by id.
pub async fn delete_user(configuration: &configuration::Configuration, id: &str) -> Result<(), Error<DeleteUserError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/user/{id}", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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
        let entity: Option<DeleteUserError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Queries for the number of deployments that fulfill given parameters. Takes the same parameters as the [Get Users](#tag/User/operation/getUsers) method.
pub async fn get_user_count(configuration: &configuration::Configuration, id: Option<&str>, id_in: Option<&str>, first_name: Option<&str>, first_name_like: Option<&str>, last_name: Option<&str>, last_name_like: Option<&str>, email: Option<&str>, email_like: Option<&str>, member_of_group: Option<&str>, member_of_tenant: Option<&str>, potential_starter: Option<&str>) -> Result<models::CountResultDto, Error<GetUserCountError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_id = id;
    let p_query_id_in = id_in;
    let p_query_first_name = first_name;
    let p_query_first_name_like = first_name_like;
    let p_query_last_name = last_name;
    let p_query_last_name_like = last_name_like;
    let p_query_email = email;
    let p_query_email_like = email_like;
    let p_query_member_of_group = member_of_group;
    let p_query_member_of_tenant = member_of_tenant;
    let p_query_potential_starter = potential_starter;

    let uri_str = format!("{}/user/count", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_id {
        req_builder = req_builder.query(&[("id", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_id_in {
        req_builder = req_builder.query(&[("idIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_first_name {
        req_builder = req_builder.query(&[("firstName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_first_name_like {
        req_builder = req_builder.query(&[("firstNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_last_name {
        req_builder = req_builder.query(&[("lastName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_last_name_like {
        req_builder = req_builder.query(&[("lastNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_email {
        req_builder = req_builder.query(&[("email", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_email_like {
        req_builder = req_builder.query(&[("emailLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_member_of_group {
        req_builder = req_builder.query(&[("memberOfGroup", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_member_of_tenant {
        req_builder = req_builder.query(&[("memberOfTenant", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_potential_starter {
        req_builder = req_builder.query(&[("potentialStarter", &param_value.to_string())]);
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
        let entity: Option<GetUserCountError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Retrieves a user's profile.
pub async fn get_user_profile(configuration: &configuration::Configuration, id: &str) -> Result<models::UserProfileDto, Error<GetUserProfileError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/user/{id}/profile", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::UserProfileDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::UserProfileDto`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetUserProfileError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Query for a list of users using a list of parameters. The size of the result set can be retrieved by using the Get User Count method. [Get User Count](#tag/User/operation/getUserCount) method.
pub async fn get_users(configuration: &configuration::Configuration, id: Option<&str>, id_in: Option<&str>, first_name: Option<&str>, first_name_like: Option<&str>, last_name: Option<&str>, last_name_like: Option<&str>, email: Option<&str>, email_like: Option<&str>, member_of_group: Option<&str>, member_of_tenant: Option<&str>, potential_starter: Option<&str>, sort_by: Option<&str>, sort_order: Option<&str>, first_result: Option<i32>, max_results: Option<i32>) -> Result<Vec<models::UserProfileDto>, Error<GetUsersError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_query_id = id;
    let p_query_id_in = id_in;
    let p_query_first_name = first_name;
    let p_query_first_name_like = first_name_like;
    let p_query_last_name = last_name;
    let p_query_last_name_like = last_name_like;
    let p_query_email = email;
    let p_query_email_like = email_like;
    let p_query_member_of_group = member_of_group;
    let p_query_member_of_tenant = member_of_tenant;
    let p_query_potential_starter = potential_starter;
    let p_query_sort_by = sort_by;
    let p_query_sort_order = sort_order;
    let p_query_first_result = first_result;
    let p_query_max_results = max_results;

    let uri_str = format!("{}/user", configuration.base_path.trim_end_matches('/'));
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = p_query_id {
        req_builder = req_builder.query(&[("id", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_id_in {
        req_builder = req_builder.query(&[("idIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_first_name {
        req_builder = req_builder.query(&[("firstName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_first_name_like {
        req_builder = req_builder.query(&[("firstNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_last_name {
        req_builder = req_builder.query(&[("lastName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_last_name_like {
        req_builder = req_builder.query(&[("lastNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_email {
        req_builder = req_builder.query(&[("email", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_email_like {
        req_builder = req_builder.query(&[("emailLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_member_of_group {
        req_builder = req_builder.query(&[("memberOfGroup", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_member_of_tenant {
        req_builder = req_builder.query(&[("memberOfTenant", &param_value.to_string())]);
    }
    if let Some(ref param_value) = p_query_potential_starter {
        req_builder = req_builder.query(&[("potentialStarter", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::UserProfileDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::UserProfileDto&gt;`")))),
        }
    } else {
        let content = resp.text().await?;
        let entity: Option<GetUsersError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Unlocks a user by id.
pub async fn unlock_user(configuration: &configuration::Configuration, id: &str) -> Result<(), Error<UnlockUserError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;

    let uri_str = format!("{}/user/{id}/unlock", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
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
        let entity: Option<UnlockUserError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Updates a user's credentials (password)
pub async fn update_credentials(configuration: &configuration::Configuration, id: &str, user_credentials_dto: Option<models::UserCredentialsDto>) -> Result<(), Error<UpdateCredentialsError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_user_credentials_dto = user_credentials_dto;

    let uri_str = format!("{}/user/{id}/credentials", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_user_credentials_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<UpdateCredentialsError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

/// Updates the profile information of an already existing user.
pub async fn update_profile(configuration: &configuration::Configuration, id: &str, user_profile_dto: Option<models::UserProfileDto>) -> Result<(), Error<UpdateProfileError>> {
    // add a prefix to parameters to efficiently prevent name collisions
    let p_path_id = id;
    let p_body_user_profile_dto = user_profile_dto;

    let uri_str = format!("{}/user/{id}/profile", configuration.base_path.trim_end_matches('/'), id=crate::apis::path_segment(p_path_id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
    req_builder = req_builder.json(&p_body_user_profile_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        let content = resp.text().await?;
        let entity: Option<UpdateProfileError> = serde_json::from_str(&content).ok();
        Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))
    }
}

