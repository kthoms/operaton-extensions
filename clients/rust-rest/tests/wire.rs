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

//! Calls against a local HTTP stub (no engine): what goes over the wire and what comes back.

use std::time::Duration;

use chrono::DateTime;
use operaton_rest_client::apis::{
    deployment_api, historic_variable_instance_api, job_api, metrics_api, process_definition_api,
    process_instance_api, task_api, version_api,
};
use operaton_rest_client::models;
use operaton_rest_client::{Configuration, Error, Upload};
use serde_json::{json, Value};
use wiremock::matchers::{method, path};
use wiremock::{Mock, MockServer, Request, ResponseTemplate};

async fn stub() -> MockServer {
    MockServer::start().await
}

fn configuration(server: &MockServer) -> Configuration {
    Configuration::new(server.uri()).unwrap()
}

async fn requests(server: &MockServer) -> Vec<Request> {
    server.received_requests().await.unwrap()
}

async fn answer(server: &MockServer, status: u16, content_type: &str, body: &str) {
    Mock::given(wiremock::matchers::any())
        .respond_with(
            ResponseTemplate::new(status).set_body_raw(body.as_bytes().to_vec(), content_type),
        )
        .mount(server)
        .await;
}

/// The date cases of the contract: (name, input, what the engine must receive).
const DATES: [(&str, &str, &str); 7] = [
    (
        "UTC",
        "2030-01-23T11:42:42.123Z",
        "2030-01-23T11:42:42.123+0000",
    ),
    (
        "+05:30",
        "2030-01-23T13:42:42.123+05:30",
        "2030-01-23T13:42:42.123+0530",
    ),
    (
        "negative offset",
        "2030-01-23T13:42:42.123-03:30",
        "2030-01-23T13:42:42.123-0330",
    ),
    (
        "microseconds",
        "2030-01-23T11:42:42.123987Z",
        "2030-01-23T11:42:42.123+0000",
    ),
    (
        "zero milliseconds",
        "2030-01-23T11:42:42Z",
        "2030-01-23T11:42:42.000+0000",
    ),
    (
        "before 1970",
        "1969-12-31T23:59:59.9996Z",
        "1969-12-31T23:59:59.999+0000",
    ),
    (
        "long before 1970",
        "1901-01-01T00:00:00.0004-01:00",
        "1901-01-01T00:00:00.000-0100",
    ),
];

fn date(text: &str) -> DateTime<chrono::FixedOffset> {
    DateTime::parse_from_rfc3339(text).unwrap()
}

#[tokio::test]
async fn dates_in_a_query_parameter() {
    for (name, input, expected) in DATES {
        let server = stub().await;
        answer(&server, 200, "application/json", r#"{"result":1}"#).await;
        metrics_api::get_metrics(
            &configuration(&server),
            "activity-instances",
            Some(date(input)),
            Some(date(input)),
        )
        .await
        .unwrap();
        let sent = requests(&server).await;
        let pairs: Vec<(String, String)> = sent[0]
            .url
            .query_pairs()
            .map(|(k, v)| (k.into_owned(), v.into_owned()))
            .collect();
        assert!(
            pairs.contains(&("startDate".to_owned(), expected.to_owned())),
            "{name}: {pairs:?}"
        );
        assert!(
            pairs.contains(&("endDate".to_owned(), expected.to_owned())),
            "{name}: {pairs:?}"
        );
    }
}

#[tokio::test]
async fn dates_in_a_body() {
    for (name, input, expected) in DATES {
        let server = stub().await;
        answer(&server, 204, "application/json", "").await;
        let dto = models::JobDuedateDto {
            duedate: Some(Some(date(input))),
            ..Default::default()
        };
        job_api::set_job_duedate(&configuration(&server), "j1", Some(dto))
            .await
            .unwrap();
        let body: Value = serde_json::from_slice(&requests(&server).await[0].body).unwrap();
        assert_eq!(body, json!({ "duedate": expected }), "{name}");
    }
}

#[tokio::test]
async fn dates_in_a_form_field() {
    for (name, input, expected) in DATES {
        let server = stub().await;
        answer(&server, 200, "application/json", r#"{"id":"d1"}"#).await;
        let file = Upload::from_bytes("a.bpmn", "<x/>").unwrap();
        deployment_api::create_deployment(
            &configuration(&server),
            None,
            None,
            None,
            None,
            Some("name"),
            Some(date(input)),
            Some(file),
        )
        .await
        .unwrap();
        let body = String::from_utf8(requests(&server).await[0].body.clone()).unwrap();
        let wanted = format!("name=\"deployment-activation-time\"\r\n\r\n{expected}\r\n");
        assert!(body.contains(&wanted), "{name}: {body}");
    }
}

#[tokio::test]
async fn dates_in_answers_are_read_in_every_form() {
    for stamp in [
        "2030-01-23T13:42:42.000+0200",
        "2030-01-23T13:42:42.000+02:00",
        "2030-01-23T11:42:42Z",
        "2030-01-23T11:42:42.000000Z",
    ] {
        let server = stub().await;
        answer(
            &server,
            200,
            "application/json",
            &json!({"id":"t","created":stamp,"due":null}).to_string(),
        )
        .await;
        let task = task_api::get_task(&configuration(&server), "t")
            .await
            .unwrap();
        assert_eq!(
            task.created.unwrap().unwrap(),
            date("2030-01-23T11:42:42Z"),
            "{stamp}"
        );
        assert_eq!(task.due, Some(None), "null stays null");
    }
}

#[tokio::test]
async fn authentication_none_basic_and_bearer() {
    let server = stub().await;
    answer(&server, 200, "application/json", r#"{"version":"2.2.3"}"#).await;
    version_api::get_rest_api_version(&configuration(&server))
        .await
        .unwrap();
    let basic = Configuration::builder()
        .base_url(server.uri())
        .basic_auth("demö", "pässword")
        .build()
        .unwrap();
    version_api::get_rest_api_version(&basic).await.unwrap();
    let bearer = Configuration::builder()
        .base_url(server.uri())
        .bearer_token("tok.en-1")
        .build()
        .unwrap();
    version_api::get_rest_api_version(&bearer).await.unwrap();
    let sent = requests(&server).await;
    assert!(sent[0].headers.get("authorization").is_none());
    let expected = format!("Basic {}", base64("demö:pässword"));
    assert_eq!(
        sent[1]
            .headers
            .get("authorization")
            .unwrap()
            .to_str()
            .unwrap(),
        expected
    );
    assert_eq!(
        sent[2]
            .headers
            .get("authorization")
            .unwrap()
            .to_str()
            .unwrap(),
        "Bearer tok.en-1"
    );
}

fn base64(text: &str) -> String {
    const ALPHABET: &[u8] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::new();
    for chunk in text.as_bytes().chunks(3) {
        let n = chunk
            .iter()
            .enumerate()
            .fold(0u32, |acc, (i, b)| acc | (u32::from(*b) << (16 - 8 * i)));
        for i in 0..4 {
            if i <= chunk.len() {
                out.push(ALPHABET[((n >> (18 - 6 * i)) & 63) as usize] as char);
            } else {
                out.push('=');
            }
        }
    }
    out
}

#[tokio::test]
async fn incomplete_or_conflicting_credentials_are_refused_and_nothing_is_sent() {
    let server = stub().await;
    answer(&server, 200, "application/json", "{}").await;
    let url = server.uri();
    let b = || Configuration::builder().base_url(url.clone());
    assert!(
        b().basic_auth("demo", "").build().is_err(),
        "empty password"
    );
    assert!(b().basic_auth("", "demo").build().is_err(), "empty user");
    assert!(b().bearer_token("").build().is_err(), "empty token");
    assert!(
        b().bearer_token("a\nb").build().is_err(),
        "line break in a token"
    );
    assert!(
        b().basic_auth("a", "b").bearer_token("c").build().is_err(),
        "both"
    );
    // fields are public: what the builder refuses is refused again at the call
    let mut c = configuration(&server);
    c.basic_auth = Some(("demo".into(), None));
    assert!(
        version_api::get_rest_api_version(&c).await.is_err(),
        "user without password"
    );
    c.basic_auth = None;
    c.bearer_access_token = Some(String::new());
    assert!(
        version_api::get_rest_api_version(&c).await.is_err(),
        "empty token"
    );
    c.bearer_access_token = Some("x\r\nInjected: 1".into());
    assert!(
        version_api::get_rest_api_version(&c).await.is_err(),
        "line break in a token"
    );
    c.bearer_access_token = Some("t".into());
    c.basic_auth = Some(("a".into(), Some("b".into())));
    assert!(version_api::get_rest_api_version(&c).await.is_err(), "both");
    assert!(requests(&server).await.is_empty(), "a call went out");
}

#[tokio::test]
async fn secrets_never_appear_in_messages_or_debug_output() {
    let secret = "s3cr3t-value";
    let b = Configuration::builder()
        .basic_auth("demo", secret)
        .build()
        .unwrap();
    let t = Configuration::builder()
        .bearer_token(secret)
        .build()
        .unwrap();
    for text in [
        format!("{b:?}"),
        format!("{t:?}"),
        format!("{:?}", Configuration::builder().bearer_token(secret)),
        format!("{:?}", Configuration::builder().basic_auth("demo", secret)),
    ] {
        assert!(!text.contains(secret), "{text}");
    }
    let mut errors = vec![];
    errors.push(
        Configuration::new(format!("http://demo:{secret}@localhost:8080/engine-rest"))
            .unwrap_err()
            .to_string(),
    );
    errors.push(
        Configuration::new(format!("http://localhost:8080/engine-rest?token={secret}"))
            .unwrap_err()
            .to_string(),
    );
    errors.push(
        Configuration::new(format!("http://localhost:8080/engine-rest#{secret}"))
            .unwrap_err()
            .to_string(),
    );
    errors.push(
        Configuration::new(format!("ftp://{secret}"))
            .unwrap_err()
            .to_string(),
    );
    errors.push(
        Configuration::new(format!("not a url {secret}"))
            .unwrap_err()
            .to_string(),
    );
    errors.push(
        Configuration::builder()
            .bearer_token(format!("{secret}\n"))
            .build()
            .unwrap_err()
            .to_string(),
    );
    for text in errors {
        assert!(!text.contains(secret), "{text}");
    }
    // user info is refused with a pointer to basic_auth
    let message = Configuration::new("http://demo:x@localhost/engine-rest")
        .unwrap_err()
        .to_string();
    assert!(message.contains("basic_auth"), "{message}");
}

#[tokio::test]
async fn a_base_url_is_checked_whatever_way_it_is_built() {
    assert!(Configuration::new("localhost:8080").is_err());
    assert!(Configuration::new("file:///etc/passwd").is_err());
    let c = Configuration::new("http://localhost:8080/engine-rest/").unwrap();
    assert_eq!(
        c.base_path, "http://localhost:8080/engine-rest",
        "trailing slash dropped"
    );
}

#[tokio::test]
async fn an_error_with_the_engines_json_body() {
    let server = stub().await;
    answer(
        &server,
        404,
        "application/json",
        r#"{"type":"InvalidRequestException","message":"Process instance x does not exist"}"#,
    )
    .await;
    let error = process_instance_api::get_process_instance(&configuration(&server), "x")
        .await
        .unwrap_err();
    assert_eq!(error.status().unwrap().as_u16(), 404);
    assert_eq!(error.engine_type(), Some("InvalidRequestException"));
    assert_eq!(
        error.engine_message(),
        Some("Process instance x does not exist")
    );
    assert!(error.body().unwrap().contains("does not exist"));
    let text = error.to_string();
    assert!(
        text.contains("404")
            && text.contains("InvalidRequestException")
            && text.contains("does not exist"),
        "{text}"
    );
    match error {
        Error::ResponseError(response) => {
            assert!(response.entity.is_some() || response.error_type.is_some())
        }
        other => panic!("{other}"),
    }
}

#[tokio::test]
async fn an_error_without_a_json_body_keeps_status_and_body() {
    let server = stub().await;
    answer(&server, 502, "text/html", "<html>Bad gateway</html>").await;
    let error = process_instance_api::get_process_instance(&configuration(&server), "x")
        .await
        .unwrap_err();
    assert_eq!(error.status().unwrap().as_u16(), 502);
    assert_eq!(error.body(), Some("<html>Bad gateway</html>"));
    assert_eq!(error.engine_type(), None);
    assert_eq!(error.engine_message(), None);
    assert!(error.to_string().contains("502"));
}

#[tokio::test]
async fn an_answer_that_cannot_be_read_names_status_url_and_body() {
    for (content_type, body) in [
        ("text/html", "<html>login</html>"),
        ("application/json", "{broken"),
    ] {
        let server = stub().await;
        answer(&server, 200, content_type, body).await;
        let error = process_instance_api::get_process_instance(&configuration(&server), "x")
            .await
            .unwrap_err();
        let Error::Unreadable(response) = &error else {
            panic!("{error}")
        };
        assert_eq!(response.status.as_u16(), 200);
        assert!(
            response.url.ends_with("/process-instance/x"),
            "{}",
            response.url
        );
        assert_eq!(response.body, body);
        let text = error.to_string();
        assert!(
            text.contains("200") && text.contains("/process-instance/x") && text.contains(body),
            "{text}"
        );
        assert!(
            std::error::Error::source(&error).is_some(),
            "the parser's error is the cause"
        );
        assert_eq!(error.status().unwrap().as_u16(), 200);
    }
}

#[tokio::test]
async fn redirects_are_not_followed() {
    let target = stub().await;
    answer(&target, 200, "application/json", "{}").await;
    for status in [301u16, 302, 307, 308] {
        let server = stub().await;
        Mock::given(wiremock::matchers::any())
            .respond_with(
                ResponseTemplate::new(status)
                    .insert_header("Location", format!("{}/login", target.uri())),
            )
            .mount(&server)
            .await;
        let result = process_instance_api::delete_process_instance(
            &configuration(&server),
            "p",
            None,
            None,
            None,
            None,
        )
        .await;
        let error = result.unwrap_err();
        assert_eq!(
            error.status().unwrap().as_u16(),
            status,
            "a {status} was reported as success"
        );
        let Error::ResponseError(response) = &error else {
            panic!("{error}")
        };
        assert!(response
            .headers
            .get("location")
            .unwrap()
            .to_str()
            .unwrap()
            .ends_with("/login"));
        assert_eq!(requests(&server).await.len(), 1);
    }
    assert!(
        requests(&target).await.is_empty(),
        "a redirect was followed"
    );
}

#[tokio::test]
async fn path_parameters_are_one_segment_each_or_refused() {
    let server = stub().await;
    answer(&server, 204, "application/json", "").await;
    let c = configuration(&server);
    for (id, var) in [
        ("..", "x"),
        (".", "x"),
        ("", "x"),
        ("1", ".."),
        ("1", "."),
        ("1", ""),
    ] {
        let error = process_instance_api::delete_process_instance_variable(&c, id, var)
            .await
            .unwrap_err();
        assert!(
            matches!(error, Error::PathParameter(_)),
            "{id:?} {var:?}: {error}"
        );
    }
    assert!(requests(&server).await.is_empty(), "a request went out");
    process_instance_api::delete_process_instance_variable(&c, "a/b c", "x%2E%2E?#ü/..")
        .await
        .unwrap();
    process_instance_api::delete_process_instance_variable(&c, "%2E%2E", "..a")
        .await
        .unwrap();
    let sent = requests(&server).await;
    assert_eq!(
        sent[0].url.path(),
        "/process-instance/a%2Fb%20c/variables/x%252E%252E%3F%23%C3%BC%2F.."
    );
    assert_eq!(
        sent[1].url.path(),
        "/process-instance/%252E%252E/variables/..a"
    );
    assert!(sent
        .iter()
        .all(|r| r.url.query().is_none() && r.url.fragment().is_none()));
}

#[tokio::test]
async fn unknown_properties_and_enum_values_do_not_break_reading() {
    let server = stub().await;
    answer(
        &server,
        200,
        "application/json",
        &json!({"id":"t","name":"n","delegationState":"SOMETHING_NEW","aFutureProperty":{"x":1}})
            .to_string(),
    )
    .await;
    let task = task_api::get_task(&configuration(&server), "t")
        .await
        .unwrap();
    assert_eq!(task.name, Some(Some("n".to_owned())));
    let state = task.delegation_state.unwrap().unwrap();
    assert_eq!(
        serde_json::to_value(&state).unwrap(),
        json!("SOMETHING_NEW"),
        "kept as text"
    );
    // known values still read as themselves
    let pending: models::task_with_attachment_and_comment_dto::DelegationState =
        serde_json::from_value(json!("PENDING")).unwrap();
    assert_eq!(
        pending,
        models::task_with_attachment_and_comment_dto::DelegationState::Pending
    );
}

#[tokio::test]
async fn variables_keep_their_types() {
    let server = stub().await;
    answer(&server, 200, "application/json", r#"{"id":"p1"}"#).await;
    let dto: models::StartProcessInstanceDto = serde_json::from_value(json!({"variables": {
        "s": {"type":"String","value":"x"},
        "i": {"type":"Integer","value":5},
        "l": {"type":"Long","value":9223372036854775807i64},
        "d": {"type":"Double","value":19.99},
        "b": {"type":"Boolean","value":true},
        "n": {"type":"String","value":null},
        "text": {"type":"String","value":"2030-01-23T13:42:42.000+0200"},
        "json": {"type":"Json","value":"{\"a\": [1, 2]}"},
    }}))
    .unwrap();
    process_definition_api::start_process_instance_by_key(&configuration(&server), "k", Some(dto))
        .await
        .unwrap();
    let body = String::from_utf8(requests(&server).await[0].body.clone()).unwrap();
    for wanted in [
        r#""l":{"value":9223372036854775807,"type":"Long"}"#,
        r#""d":{"value":19.99,"type":"Double"}"#,
        r#""i":{"value":5,"type":"Integer"}"#,
        r#""b":{"value":true,"type":"Boolean"}"#,
        r#""n":{"value":null,"type":"String"}"#,
        r#""text":{"value":"2030-01-23T13:42:42.000+0200","type":"String"}"#,
        r#""json":{"value":"{\"a\": [1, 2]}","type":"Json"}"#,
    ] {
        assert!(body.contains(wanted), "{wanted} is not in {body}");
    }
}

#[tokio::test]
async fn variables_are_read_with_their_types() {
    let server = stub().await;
    answer(
        &server,
        200,
        "application/json",
        r#"{"l":{"type":"Long","value":9223372036854775807},"d":{"type":"Double","value":5.0},"i":{"type":"Integer","value":-3},"s":{"type":"String","value":"2030-01-23T13:42:42.000+0200"},"n":{"type":"Null","value":null},"j":{"type":"Json","value":"{\"a\":1}"}}"#,
    )
    .await;
    let variables =
        process_instance_api::get_process_instance_variables(&configuration(&server), "p", None)
            .await
            .unwrap();
    let value = |name: &str| {
        variables[name]
            .value
            .clone()
            .unwrap()
            .unwrap_or(Value::Null)
    };
    assert_eq!(value("l").as_i64(), Some(i64::MAX));
    assert!(
        value("d").is_f64() && value("d").as_f64() == Some(5.0),
        "a double stays a double: {:?}",
        value("d")
    );
    assert_eq!(value("i").as_i64(), Some(-3));
    assert_eq!(
        value("s"),
        json!("2030-01-23T13:42:42.000+0200"),
        "a date-like string stays a string"
    );
    assert_eq!(value("n"), Value::Null);
    assert_eq!(
        value("j"),
        json!("{\"a\":1}"),
        "the text of Json is not parsed"
    );
}

#[tokio::test]
async fn untyped_values_take_a_string_number_or_boolean() {
    // the object-typed value of the history queries and answers
    let server = stub().await;
    answer(&server, 200, "application/json", r#"[{"id":"v","name":"n","value":"text"},{"id":"w","value":5},{"id":"x","value":true},{"id":"y","value":1.5}]"#).await;
    let c = configuration(&server);
    let mut query = None;
    for value in [json!("plain"), json!(5), json!(true)] {
        query = Some(value.clone());
        let found = historic_variable_instance_api::get_historic_variable_instances(
            &c,
            None,
            None,
            Some(value),
            None,
            None,
            None,
            None,
            None,
            None,
            None,
            None,
            None,
            None,
            None,
            None,
            None,
            None,
            None,
            None,
            None,
            None,
            None,
            None,
            None,
            None,
        )
        .await;
        found.unwrap();
    }
    let sent = requests(&server).await;
    let values: Vec<String> = sent
        .iter()
        .map(|r| {
            r.url
                .query_pairs()
                .find(|(k, _)| k == "variableValue")
                .unwrap()
                .1
                .into_owned()
        })
        .collect();
    assert_eq!(values, ["plain", "5", "true"], "{query:?}");
    let list = historic_variable_instance_api::get_historic_variable_instances(
        &c, None, None, None, None, None, None, None, None, None, None, None, None, None, None,
        None, None, None, None, None, None, None, None, None, None, None,
    )
    .await
    .unwrap();
    let values: Vec<Value> = list
        .iter()
        .map(|v| v.value.clone().unwrap().unwrap())
        .collect();
    assert_eq!(values, [json!("text"), json!(5), json!(true), json!(1.5)]);
    let dto: models::HistoricVariableInstanceQueryDto =
        serde_json::from_value(json!({"variableValue": "x"})).unwrap();
    assert_eq!(
        serde_json::to_value(&dto).unwrap(),
        json!({"variableValue": "x"})
    );
}

#[tokio::test]
async fn a_timeout_ends_the_call() {
    let server = stub().await;
    Mock::given(path("/version"))
        .respond_with(
            ResponseTemplate::new(200)
                .set_body_raw(r#"{"version":"x"}"#, "application/json")
                .set_delay(Duration::from_secs(3)),
        )
        .mount(&server)
        .await;
    let c = Configuration::builder()
        .base_url(server.uri())
        .timeout(Duration::from_millis(200))
        .build()
        .unwrap();
    let started = std::time::Instant::now();
    let error = version_api::get_rest_api_version(&c).await.unwrap_err();
    assert!(started.elapsed() < Duration::from_secs(2));
    match error {
        Error::Reqwest(e) => assert!(e.is_timeout(), "{e}"),
        other => panic!("{other}"),
    }
}

#[tokio::test]
async fn the_default_timeout_is_thirty_seconds_and_unrepresentable_ones_are_refused() {
    assert_eq!(
        Configuration::builder().build().unwrap().timeout,
        Some(Duration::from_secs(30))
    );
    assert_eq!(
        Configuration::builder()
            .no_timeout()
            .build()
            .unwrap()
            .timeout,
        None
    );
    assert!(Configuration::builder()
        .timeout(Duration::ZERO)
        .build()
        .is_err());
    assert!(Configuration::builder()
        .timeout(Duration::MAX)
        .build()
        .is_err());
}

#[tokio::test]
async fn binary_answers_arrive_byte_for_byte_and_forms_as_text() {
    let bytes: Vec<u8> = (0..=255u8)
        .chain([0, 255, 13, 10, 0xEF, 0xBB, 0xBF])
        .collect();
    let server = stub().await;
    Mock::given(path("/process-definition/d/diagram"))
        .respond_with(ResponseTemplate::new(200).set_body_raw(bytes.clone(), "image/png"))
        .mount(&server)
        .await;
    Mock::given(path("/task/t/rendered-form"))
        .respond_with(
            ResponseTemplate::new(200).set_body_raw("<form>ü</form>", "application/xhtml+xml"),
        )
        .mount(&server)
        .await;
    Mock::given(path("/job/j/stacktrace"))
        .respond_with(
            ResponseTemplate::new(200).set_body_raw("java.lang.Error\n\tat x", "text/plain"),
        )
        .mount(&server)
        .await;
    let c = configuration(&server);
    let diagram = process_definition_api::get_process_definition_diagram(&c, "d")
        .await
        .unwrap();
    assert_eq!(diagram.bytes().await.unwrap().to_vec(), bytes);
    assert_eq!(
        task_api::get_rendered_form(&c, "t").await.unwrap(),
        "<form>ü</form>"
    );
    assert_eq!(
        job_api::get_stacktrace(&c, "j").await.unwrap(),
        "java.lang.Error\n\tat x"
    );
}

#[tokio::test]
async fn an_upload_keeps_its_file_name_from_memory_and_from_a_file() {
    let dir = std::env::temp_dir().join(format!("operaton-rest-client-{}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    let file = dir.join("from-disk.bpmn");
    std::fs::write(&file, [0u8, 1, 2, 255]).unwrap();
    let uploads = [
        Upload::from_bytes("in-memory.bpmn", vec![3u8, 4, 5]).unwrap(),
        Upload::from_path(&file).await.unwrap(),
    ];
    for (upload, name) in uploads
        .into_iter()
        .zip(["in-memory.bpmn", "from-disk.bpmn"])
    {
        let server = stub().await;
        answer(&server, 200, "application/json", r#"{"id":"d"}"#).await;
        deployment_api::create_deployment(
            &configuration(&server),
            None,
            None,
            None,
            None,
            None,
            None,
            Some(upload),
        )
        .await
        .unwrap();
        let body = requests(&server).await[0].body.clone();
        let text = String::from_utf8_lossy(&body);
        assert!(
            text.contains(&format!("name=\"data\"; filename=\"{name}\"")),
            "{text}"
        );
    }
    std::fs::remove_dir_all(&dir).unwrap();
    assert!(
        Upload::from_bytes("", vec![1]).is_err(),
        "a part without a name is refused"
    );
    assert!(Upload::from_path("/").await.is_err());
    assert!(Upload::from_path(dir.join("missing")).await.is_err());
}

#[tokio::test]
async fn binary_variable_upload_sends_the_value_type_and_the_bytes() {
    let server = stub().await;
    answer(&server, 204, "application/json", "").await;
    let upload = Upload::from_bytes("scan.pdf", vec![0u8, 255, 1])
        .unwrap()
        .media_type("application/pdf")
        .unwrap();
    process_instance_api::set_process_instance_variable_binary(
        &configuration(&server),
        "p",
        "attachment",
        Some(upload),
        Some("File"),
    )
    .await
    .unwrap();
    let body = requests(&server).await[0].body.clone();
    let text = String::from_utf8_lossy(&body);
    assert!(
        text.contains("filename=\"scan.pdf\"")
            && text.contains("application/pdf")
            && text.contains("name=\"valueType\"\r\n\r\nFile"),
        "{text}"
    );
    assert!(body.windows(3).any(|w| w == [0u8, 255, 1]));
    assert!(Upload::from_bytes("a", vec![])
        .unwrap()
        .media_type("not a media type")
        .is_err());
}

#[tokio::test]
async fn the_request_has_the_expected_method_path_and_user_agent() {
    let server = stub().await;
    Mock::given(method("GET"))
        .and(path("/version"))
        .respond_with(
            ResponseTemplate::new(200).set_body_raw(r#"{"version":"2.2.3"}"#, "application/json"),
        )
        .mount(&server)
        .await;
    let version = version_api::get_rest_api_version(&configuration(&server))
        .await
        .unwrap();
    assert_eq!(version.version, Some(Some("2.2.3".to_owned())));
    let agent = requests(&server).await[0]
        .headers
        .get("user-agent")
        .unwrap()
        .to_str()
        .unwrap()
        .to_owned();
    assert!(agent.starts_with("operaton-rest-client/"), "{agent}");
}

#[tokio::test]
async fn no_content_is_none_where_the_document_lists_it_next_to_a_body() {
    let server = stub().await;
    Mock::given(path("/task/a/complete"))
        .respond_with(ResponseTemplate::new(204))
        .mount(&server)
        .await;
    Mock::given(path("/task/b/complete"))
        .respond_with(
            ResponseTemplate::new(200)
                .set_body_raw(r#"{"x":{"type":"String","value":"y"}}"#, "application/json"),
        )
        .mount(&server)
        .await;
    let c = configuration(&server);
    assert!(task_api::complete(&c, "a", None).await.unwrap().is_none());
    assert_eq!(
        task_api::complete(&c, "b", None)
            .await
            .unwrap()
            .unwrap()
            .len(),
        1
    );
}

#[tokio::test]
async fn a_trailing_slash_does_not_give_a_double_slash_whatever_way_the_configuration_was_made() {
    let server = stub().await;
    Mock::given(method("GET"))
        .and(path("/version"))
        .respond_with(
            ResponseTemplate::new(200).set_body_raw(r#"{"version":"2.2.2"}"#, "application/json"),
        )
        .mount(&server)
        .await;
    // through the builder
    let built = Configuration::new(format!("{}/", server.uri())).unwrap();
    version_api::get_rest_api_version(&built).await.unwrap();
    // the field is public: set by hand
    let mut by_hand = configuration(&server);
    by_hand.base_path = format!("{}//", server.uri());
    version_api::get_rest_api_version(&by_hand).await.unwrap();
    let paths: Vec<String> = requests(&server)
        .await
        .iter()
        .map(|r| r.url.path().to_owned())
        .collect();
    assert_eq!(paths, ["/version", "/version"]);
}

#[tokio::test]
async fn a_success_answer_that_is_valid_json_but_does_not_fit_is_an_unreadable_answer() {
    let server = stub().await;
    for (body, what) in [
        (r#""a string""#, "a string instead of an object"),
        (r#"{"version":5}"#, "a number instead of a string"),
    ] {
        server.reset().await;
        Mock::given(path("/version"))
            .respond_with(ResponseTemplate::new(200).set_body_raw(body, "application/json"))
            .mount(&server)
            .await;
        let error = version_api::get_rest_api_version(&configuration(&server))
            .await
            .unwrap_err();
        let Error::Unreadable(r) = &error else {
            panic!("{what}: {error}")
        };
        assert_eq!(r.status.as_u16(), 200);
        assert!(
            r.url.ends_with("/version") && r.body == body,
            "{what}: {error}"
        );
        assert!(
            std::error::Error::source(&error).is_some(),
            "the parser's error is the cause"
        );
    }
    // a date that is no date, in a typed property
    server.reset().await;
    Mock::given(path("/task/t"))
        .respond_with(
            ResponseTemplate::new(200)
                .set_body_raw(r#"{"id":"t","due":"tomorrow"}"#, "application/json"),
        )
        .mount(&server)
        .await;
    let error = task_api::get_task(&configuration(&server), "t")
        .await
        .unwrap_err();
    assert!(matches!(error, Error::Unreadable(_)), "{error}");
}

#[tokio::test]
async fn a_connection_error_names_its_reason() {
    // a port nobody listens on
    let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
    let port = listener.local_addr().unwrap().port();
    drop(listener);
    let configuration = Configuration::new(format!("http://127.0.0.1:{port}")).unwrap();
    let error = version_api::get_rest_api_version(&configuration)
        .await
        .unwrap_err();
    assert!(matches!(error, Error::Reqwest(_)));
    let text = error.to_string().to_lowercase();
    assert!(
        text.contains("refused") || text.contains("connect"),
        "{text}"
    );
    assert!(
        text.matches(':').count() >= 2,
        "the causes are in the message: {text}"
    );
}

#[tokio::test]
async fn basic_credentials_are_sent_as_utf8_and_odd_tokens_are_refused() {
    let server = stub().await;
    Mock::given(path("/version"))
        .respond_with(
            ResponseTemplate::new(200).set_body_raw(r#"{"version":"2.2.2"}"#, "application/json"),
        )
        .mount(&server)
        .await;
    let basic = Configuration::builder()
        .base_url(server.uri())
        .basic_auth("demo", "päss€")
        .build()
        .unwrap();
    version_api::get_rest_api_version(&basic).await.unwrap();
    let sent = requests(&server).await;
    // base64 of the UTF-8 bytes of "demo:päss€"
    assert_eq!(
        sent[0]
            .headers
            .get("authorization")
            .unwrap()
            .to_str()
            .unwrap(),
        "Basic ZGVtbzpww6Rzc+KCrA=="
    );

    for token in ["tökén", "with space", "tab\there", "ctl\u{7}"] {
        let error = Configuration::builder()
            .base_url(server.uri())
            .bearer_token(token)
            .build()
            .unwrap_err();
        let text = format!("{error} {error:?}");
        assert!(
            !text.contains(token.trim_end_matches('\u{7}')) || token.len() < 4,
            "the token is repeated: {text}"
        );
    }
}

#[tokio::test]
async fn response_headers_are_not_in_the_text_or_debug_form_of_an_error() {
    let server = stub().await;
    Mock::given(path("/version"))
        .respond_with(
            ResponseTemplate::new(302)
                .insert_header("Set-Cookie", "session=planted-cookie")
                .insert_header("Location", "https://elsewhere.example/?token=planted-token"),
        )
        .mount(&server)
        .await;
    let error = version_api::get_rest_api_version(&configuration(&server))
        .await
        .unwrap_err();
    let text = format!("{error} {error:?}");
    assert!(!text.contains("planted"), "{text}");
    let Error::ResponseError(response) = &error else {
        panic!("{error}")
    };
    assert_eq!(
        response.headers.get("set-cookie").unwrap(),
        "session=planted-cookie"
    );
    assert!(response
        .headers
        .get("location")
        .unwrap()
        .to_str()
        .unwrap()
        .contains("planted-token"));
}

#[tokio::test]
async fn an_unreadable_2xx_is_never_an_empty_result() {
    use wiremock::ResponseTemplate as R;
    let server = stub().await;
    let c = configuration(&server);
    let json = |b: &'static [u8]| R::new(200).set_body_raw(b, "application/json");
    let bodies: Vec<(&str, R)> = vec![
        ("empty body", json(b"")),
        ("null", json(b"null")),
        (
            "html",
            R::new(200).set_body_raw("<html>login</html>", "text/html"),
        ),
        (
            "html with a json body",
            R::new(200).set_body_raw("<html>", "application/json"),
        ),
        (
            "bad utf-8",
            R::new(200).set_body_raw(b"[\"\xff\"]".to_vec(), "application/json"),
        ),
        (
            "unknown charset",
            R::new(200).set_body_raw("[]", "application/json; charset=utf-16"),
        ),
        ("no content type", R::new(200).set_body_bytes("[]")),
    ];
    for (what, template) in bodies {
        server.reset().await;
        Mock::given(wiremock::matchers::any())
            .respond_with(template)
            .mount(&server)
            .await;
        // a model, a list of models, a map
        let model = version_api::get_rest_api_version(&c).await;
        let list = task_api::query_tasks(&c, None, None, None).await;
        let map = process_instance_api::get_process_instance_variables(&c, "x", None).await;
        let list_of_strings =
            operaton_rest_client::apis::deployment_api::get_deployment_resources(&c, "x")
                .await
                .map(|_| ());
        assert!(
            matches!(model, Err(Error::Unreadable(_))),
            "model, {what}: {model:?}"
        );
        assert!(
            matches!(list, Err(Error::Unreadable(_))),
            "list, {what}: {list:?}"
        );
        assert!(
            matches!(map, Err(Error::Unreadable(_))),
            "map, {what}: {map:?}"
        );
        assert!(
            matches!(list_of_strings, Err(Error::Unreadable(_))),
            "list, {what}: {list_of_strings:?}"
        );
    }
    // a list or a map of the wrong shape
    server.reset().await;
    Mock::given(wiremock::matchers::any())
        .respond_with(json(b"{}"))
        .mount(&server)
        .await;
    assert!(
        matches!(
            task_api::query_tasks(&c, None, None, None).await,
            Err(Error::Unreadable(_))
        ),
        "an object for a list"
    );
    server.reset().await;
    Mock::given(wiremock::matchers::any())
        .respond_with(json(b"[]"))
        .mount(&server)
        .await;
    assert!(
        matches!(
            process_instance_api::get_process_instance_variables(&c, "x", None).await,
            Err(Error::Unreadable(_))
        ),
        "a list for a map"
    );
}

#[tokio::test]
async fn an_operation_without_a_return_value_answered_with_html_is_an_error() {
    let server = stub().await;
    Mock::given(wiremock::matchers::any())
        .respond_with(
            ResponseTemplate::new(200)
                .set_body_raw("<html>please log in</html>", "text/html; charset=utf-8"),
        )
        .mount(&server)
        .await;
    let error = task_api::claim(&configuration(&server), "t", None)
        .await
        .unwrap_err();
    let Error::Unreadable(r) = &error else {
        panic!("{error}")
    };
    assert!(
        r.body.contains("please log in") && r.url.ends_with("/task/t/claim"),
        "{error}"
    );
    // 204 stays a success
    server.reset().await;
    Mock::given(wiremock::matchers::any())
        .respond_with(ResponseTemplate::new(204))
        .mount(&server)
        .await;
    task_api::claim(&configuration(&server), "t", None)
        .await
        .unwrap();
}

#[test]
fn the_configuration_is_shared_between_threads() {
    fn shared<T: Send + Sync + Clone>() {}
    shared::<Configuration>();
}

#[tokio::test]
async fn the_body_of_an_error_answer_is_never_dropped_because_it_is_not_utf8() {
    let server = stub().await;
    // "Fehler: Zähler" in latin-1, declared; and the same without a declared charset
    let latin1 = b"Fehler: Z\xe4hler".to_vec();
    for (content_type, expected) in [
        ("text/plain; charset=iso-8859-1", "Fehler: Zähler"),
        ("text/plain", "Fehler: Z\u{fffd}hler"),
    ] {
        server.reset().await;
        Mock::given(wiremock::matchers::any())
            .respond_with(ResponseTemplate::new(502).set_body_raw(latin1.clone(), content_type))
            .mount(&server)
            .await;
        let c = configuration(&server);
        // an operation with a model result, one with a binary result and one without a result
        let model = version_api::get_rest_api_version(&c).await.unwrap_err();
        let binary = process_definition_api::get_process_definition_diagram_by_key(&c, "k")
            .await
            .unwrap_err();
        let none = task_api::claim(&c, "t", None).await.unwrap_err();
        for error in [model.to_string(), binary.to_string(), none.to_string()] {
            assert!(
                error.contains("502") && error.contains(expected),
                "{content_type}: {error}"
            );
        }
        assert_eq!(model.body(), Some(expected));
    }
}
