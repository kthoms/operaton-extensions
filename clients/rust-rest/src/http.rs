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

//! What every generated call does after it has built its request: the credentials check, the
//! bearer token, the timeout, sending, and refusing a redirect.

use crate::configuration::{check_credentials, Configuration, ConfigurationError};
use crate::error::{Error, ResponseContent};

/// Why a request failed before the generated code looked at the answer; converts into every
/// operation's [`Error`].
#[derive(Debug)]
pub(crate) enum SendError {
    Reqwest(reqwest::Error),
    Configuration(ConfigurationError),
    Redirect(Box<ResponseContent<()>>),
}

impl<T> From<SendError> for Error<T> {
    fn from(e: SendError) -> Self {
        match e {
            SendError::Reqwest(e) => Error::Reqwest(e),
            SendError::Configuration(e) => Error::Configuration(e),
            SendError::Redirect(r) => {
                let mut content = ResponseContent::new(r.status, r.content, None);
                content.headers = r.headers;
                Error::ResponseError(Box::new(content))
            }
        }
    }
}

impl From<reqwest::Error> for SendError {
    fn from(e: reqwest::Error) -> Self {
        SendError::Reqwest(e)
    }
}

/// Adds the bearer token and the deadline to a request the generated code has built (with the
/// basic authentication, the document declares that one) and sends it. A 3xx answer is an error:
/// a write that was redirected has not happened, and a redirect must not carry the body to
/// another host.
pub(crate) async fn send(
    configuration: &Configuration,
    mut request: reqwest::RequestBuilder,
) -> Result<reqwest::Response, SendError> {
    check_credentials(
        &configuration.basic_auth,
        &configuration.bearer_access_token,
    )
    .map_err(SendError::Configuration)?;
    if let Some(token) = &configuration.bearer_access_token {
        request = request.bearer_auth(token);
    }
    if let Some(timeout) = configuration.timeout {
        request = request.timeout(timeout);
    }
    let response = configuration.client.execute(request.build()?).await?;
    if response.status().is_redirection() {
        let status = response.status();
        let headers = response.headers().clone();
        let body = response.text().await?;
        return Err(SendError::Redirect(Box::new(ResponseContent {
            headers,
            ..ResponseContent::new(status, body, None)
        })));
    }
    Ok(response)
}

/// The text of an untyped value in a query parameter: a string as it is, anything else as JSON.
pub(crate) fn query_value(value: &serde_json::Value) -> Result<String, serde_json::Error> {
    match value {
        serde_json::Value::String(text) => Ok(text.clone()),
        other => serde_json::to_string(other),
    }
}

fn unreadable<T>(status: reqwest::StatusCode, url: &str, body: &str, reason: String) -> Error<T> {
    use serde::de::Error as _;
    Error::unreadable(status, url, body, serde_json::Error::custom(reason))
}

/// The charset parameter of a content type, when there is one.
fn charset(content_type: &str) -> Option<String> {
    content_type.split(';').skip(1).find_map(|parameter| {
        let (name, value) = parameter.split_once('=')?;
        name.trim()
            .eq_ignore_ascii_case("charset")
            .then(|| value.trim().trim_matches('"').to_ascii_lowercase())
    })
}

/// The body of a success answer as text, strictly: bytes that are not UTF-8 and a charset other
/// than UTF-8 (or ASCII) are an unreadable answer, not text with replacement characters.
pub(crate) async fn read_text<T>(
    response: reqwest::Response,
    status: reqwest::StatusCode,
    url: &str,
) -> Result<String, Error<T>> {
    let declared = response
        .headers()
        .get(reqwest::header::CONTENT_TYPE)
        .and_then(|value| value.to_str().ok())
        .and_then(charset);
    let bytes = response.bytes().await?;
    if let Some(declared) = declared {
        if !matches!(declared.as_str(), "utf-8" | "utf8" | "us-ascii" | "ascii") {
            return Err(unreadable(
                status,
                url,
                &String::from_utf8_lossy(&bytes),
                format!("the answer declares the charset {declared:?}, only UTF-8 is read"),
            ));
        }
    }
    String::from_utf8(bytes.to_vec()).map_err(|e| {
        unreadable(
            status,
            url,
            &String::from_utf8_lossy(e.as_bytes()),
            format!("the answer is not UTF-8: {}", e.utf8_error()),
        )
    })
}

/// An operation without a return value that is answered with HTML got a login page or a proxy's
/// page, not the engine (which never answers HTML there).
pub(crate) async fn refuse_html<T>(
    response: reqwest::Response,
    status: reqwest::StatusCode,
    url: &str,
) -> Result<(), Error<T>> {
    let html = response
        .headers()
        .get(reqwest::header::CONTENT_TYPE)
        .and_then(|value| value.to_str().ok())
        .is_some_and(|value| {
            value
                .trim_start()
                .to_ascii_lowercase()
                .starts_with("text/html")
        });
    if !html {
        return Ok(());
    }
    let body = response.text().await?;
    Err(unreadable(
        status,
        url,
        &body,
        "the answer is HTML where the engine answers no content (a login page?)".to_owned(),
    ))
}
