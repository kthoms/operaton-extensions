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

//! Every operation with a path parameter (the list is generated from the generated code,
//! `operations.rs`) is called once per path parameter with "", "." and "..": it is refused before
//! anything is sent, because a URL parser would resolve `..` and name another resource. A value with
//! characters that need encoding is sent, percent-encoded, in its one segment.

#[rustfmt::skip]
mod operations;

use operaton_rest_client::Configuration;
use wiremock::matchers::any;
use wiremock::{Mock, MockServer, ResponseTemplate};

#[tokio::test]
async fn empty_dot_and_dot_dot_are_refused_by_every_operation() {
    let server = MockServer::builder().start().await;
    Mock::given(any())
        .respond_with(ResponseTemplate::new(200))
        .mount(&server)
        .await;
    let configuration = Configuration::new(server.uri()).unwrap();
    for value in ["", ".", ".."] {
        let calls = operations::call_all(&configuration, value).await;
        assert_eq!(calls.len(), 292, "one call per path parameter of the API");
        for call in &calls {
            assert!(
                call.refused,
                "{}: {} = {value:?} was not refused",
                call.function, call.field
            );
        }
    }
    assert!(
        server.received_requests().await.unwrap().is_empty(),
        "a request went out"
    );
}

#[tokio::test]
async fn other_values_stay_in_their_one_segment() {
    let server = MockServer::builder().start().await;
    Mock::given(any())
        .respond_with(ResponseTemplate::new(404))
        .mount(&server)
        .await;
    let configuration = Configuration::new(server.uri()).unwrap();
    let value = "a/b ?#%..ä";
    let calls = operations::call_all(&configuration, value).await;
    assert!(
        calls.iter().all(|call| !call.refused),
        "a value with a slash was refused"
    );
    let requests = server.received_requests().await.unwrap();
    assert_eq!(requests.len(), 292);
    for request in &requests {
        let path = request.url.path();
        assert!(path.contains("a%2Fb%20%3F%23%25..%C3%A4"), "{path}");
        assert!(
            request.url.query().is_none() && request.url.fragment().is_none(),
            "{}",
            request.url
        );
    }
}
