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

//! Every operation whose answer may be no content (the list is generated from the OpenAPI document,
//! `operations.rs`: the operations that it gives a 204 next to a 2xx with a body, and the three that
//! every engine answers with 204 without documenting it) has a result type with room for "nothing",
//! and a 204 is `Ok(None)`: never an error, never an empty value that looks like content.

#[rustfmt::skip]
mod operations;

use operaton_rest_client::Configuration;
use wiremock::matchers::any;
use wiremock::{Mock, MockServer, ResponseTemplate};

#[tokio::test]
async fn a_204_is_no_result_for_every_operation_that_may_answer_one() {
    let server = MockServer::builder().start().await;
    Mock::given(any())
        .respond_with(ResponseTemplate::new(204))
        .mount(&server)
        .await;
    let configuration = Configuration::new(server.uri()).unwrap();
    let results = operations::call_all(&configuration).await;
    assert_eq!(results.len(), 18, "15 documented and 3 undocumented");
    for (function, none) in &results {
        assert!(*none, "{function}: a 204 was not Ok(None)");
    }
}
