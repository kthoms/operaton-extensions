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
//! What every generated call does after it has built its request: the credentials, the timeout,
//! sending, and the one place that reads every answer outside 2xx.

use std::borrow::Cow;

use crate::configuration::Configuration;
use crate::error::{Error, ErrorEntity, ResponseContent};

/// Why a request failed before the generated code looked at the answer; converts into every
/// operation's [`Error`].
#[derive(Debug)]
pub(crate) enum SendError {
    /// The request could not be built: nothing was sent.
    Request(reqwest::Error),
    /// No answer.
    Reqwest(reqwest::Error),
    /// An answer outside 2xx, 4xx and 5xx (a redirect that is not followed, an informational
    /// status that ends the exchange, 600 or 999) that the chokepoint has already read.
    Response(Box<ResponseContent<()>>),
}

impl<T> From<SendError> for Error<T> {
    fn from(e: SendError) -> Self {
        match e {
            SendError::Request(e) => Error::Request(e),
            SendError::Reqwest(e) => Error::Reqwest(e),
            SendError::Response(r) => Error::ResponseError(Box::new(r.without_entity())),
        }
    }
}

/// Adds the credentials and the deadline to a request the generated code has built and sends it.
/// Every status outside 2xx is an error of the call: 4xx and 5xx are read by the generated code
/// (it picks the typed entity of the status), every other one (3xx, 1xx such as 101, 600, 999) is
/// read here. A write that was redirected has not happened, and a redirect must not carry the body
/// to another host (the client of a configuration never follows one).
pub(crate) async fn send(
    configuration: &Configuration,
    mut request: reqwest::RequestBuilder,
) -> Result<reqwest::Response, SendError> {
    if let Some(basic) = &configuration.basic_auth {
        request = request.basic_auth(basic.user(), Some(basic.password()));
    }
    if let Some(token) = &configuration.bearer_access_token {
        request = request.bearer_auth(token);
    }
    if let Some(timeout) = configuration.timeout {
        request = request.timeout(timeout);
    }
    let request = request
        .build()
        .map_err(|e| SendError::Request(e.without_url()))?;
    let response = configuration
        .client
        .execute(request)
        .await
        .map_err(|e| SendError::Reqwest(e.without_url()))?;
    let status = response.status();
    if !status.is_success() && !status.is_client_error() && !status.is_server_error() {
        return Err(SendError::Response(Box::new(read_content(response).await)));
    }
    Ok(response)
}

/// Decodes a body with the charset the answer declares, else UTF-8; invalid bytes become
/// replacement characters (an error answer's body is never dropped).
fn decode(bytes: &[u8], content_type: Option<&str>) -> String {
    let encoding = content_type
        .and_then(charset)
        .and_then(|label| encoding_rs::Encoding::for_label_no_replacement(label.as_bytes()))
        .unwrap_or(encoding_rs::UTF_8);
    let (text, _, _): (Cow<str>, _, _) = encoding.decode(bytes);
    text.into_owned()
}

/// Reads the status, the headers and as much of the body as arrives. The one place that reads an
/// answer outside 2xx: when the body is cut short (the connection closed, the deadline passed) the
/// status is still the answer's, the part that was read is the content, and the read error is kept
/// as the cause.
async fn read_content(mut response: reqwest::Response) -> ResponseContent<()> {
    let status = response.status();
    let headers = response.headers().clone();
    let mut bytes = Vec::new();
    let mut read_error = None;
    loop {
        match response.chunk().await {
            Ok(Some(chunk)) => bytes.extend_from_slice(&chunk),
            Ok(None) => break,
            Err(e) => {
                read_error = Some(e);
                break;
            }
        }
    }
    let content_type = headers
        .get(reqwest::header::CONTENT_TYPE)
        .and_then(|value| value.to_str().ok());
    let content = decode(&bytes, content_type);
    ResponseContent::new(status, headers, content, read_error)
}

/// The error of an answer outside 2xx, with the typed body of the variant the document names for
/// exactly this status.
pub(crate) async fn error_response<T: ErrorEntity>(response: reqwest::Response) -> Error<T> {
    let content = read_content(response).await;
    let entity = T::from_status(content.status.as_u16(), &content.content);
    let mut content = content.without_entity::<T>();
    content.entity = entity;
    Error::ResponseError(Box::new(content))
}

/// The text of an untyped value in a query parameter: a string as it is, anything else as JSON.
pub(crate) fn query_value(value: &serde_json::Value) -> Result<String, serde_json::Error> {
    match value {
        serde_json::Value::String(text) => Ok(text.clone()),
        other => serde_json::to_string(other),
    }
}

fn unreadable<T>(
    status: reqwest::StatusCode,
    url: &str,
    headers: &reqwest::header::HeaderMap,
    body: &str,
    reason: String,
) -> Error<T> {
    use serde::de::Error as _;
    Error::unreadable(
        status,
        url,
        headers,
        body,
        serde_json::Error::custom(reason),
    )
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

/// The whole body of a success answer. A body that ends early (the connection drops, or it stalls
/// until the timeout) is an unreadable answer with the status, the URL, the part that arrived and
/// the reason, never a complete result.
async fn read_all<T>(
    mut response: reqwest::Response,
    status: reqwest::StatusCode,
    url: &str,
) -> Result<Vec<u8>, Error<T>> {
    let headers = response.headers().clone();
    let mut bytes = Vec::new();
    loop {
        match response.chunk().await {
            Ok(Some(chunk)) => bytes.extend_from_slice(&chunk),
            Ok(None) => return Ok(bytes),
            Err(error) => {
                return Err(Error::cut_short(
                    status,
                    url,
                    &headers,
                    &String::from_utf8_lossy(&bytes),
                    error,
                ))
            }
        }
    }
}

/// The body of a success answer as text, strictly: bytes that are not UTF-8 and a charset other
/// than UTF-8 (or ASCII) are an unreadable answer, not text with replacement characters.
pub(crate) async fn read_text<T>(
    response: reqwest::Response,
    status: reqwest::StatusCode,
    url: &str,
) -> Result<String, Error<T>> {
    let headers = response.headers().clone();
    let declared = headers
        .get(reqwest::header::CONTENT_TYPE)
        .and_then(|value| value.to_str().ok())
        .and_then(charset);
    let bytes = read_all(response, status, url).await?;
    if let Some(declared) = declared {
        if !matches!(declared.as_str(), "utf-8" | "utf8" | "us-ascii" | "ascii") {
            return Err(unreadable(
                status,
                url,
                &headers,
                &String::from_utf8_lossy(&bytes),
                format!("the answer declares the charset {declared:?}, only UTF-8 is read"),
            ));
        }
    }
    String::from_utf8(bytes).map_err(|e| {
        unreadable(
            status,
            url,
            &headers,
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
    let headers = response.headers().clone();
    let html = headers
        .get(reqwest::header::CONTENT_TYPE)
        .and_then(|value| value.to_str().ok())
        .is_some_and(|value| {
            value
                .trim_start()
                .to_ascii_lowercase()
                .starts_with("text/html")
        });
    // the body is read in any case: one that ends early is no success
    let bytes = read_all(response, status, url).await?;
    if !html {
        return Ok(());
    }
    let body = String::from_utf8_lossy(&bytes);
    Err(unreadable(
        status,
        url,
        &headers,
        &body,
        "the answer is HTML where the engine answers no content (a login page?)".to_owned(),
    ))
}

/// Reads the JSON of an answer. A derived struct also reads a JSON array (as a sequence of its
/// fields, each of them optional), so `[]` would be an `Ok` model without any content, and `[[]]`
/// a list with one: an array is refused wherever a model is due, at the top and nested.
pub(crate) fn parse_model<T: serde::de::DeserializeOwned>(
    content: &str,
) -> Result<T, serde_json::Error> {
    let mut deserializer = serde_json::Deserializer::from_str(content);
    let value = T::deserialize(crate::strict::Strict(&mut deserializer))?;
    deserializer.end()?;
    Ok(value)
}
