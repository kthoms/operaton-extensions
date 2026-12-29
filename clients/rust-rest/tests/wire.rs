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
    MockServer::builder().start().await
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
            metrics_api::GetMetricsParams {
                start_date: Some(date(input)),
                end_date: Some(date(input)),
                ..metrics_api::GetMetricsParams::new("activity-instances".to_owned())
            },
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
        job_api::set_job_duedate(
            &configuration(&server),
            job_api::SetJobDuedateParams {
                job_duedate_dto: Some(dto),
                ..job_api::SetJobDuedateParams::new("j1".to_owned())
            },
        )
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
            deployment_api::CreateDeploymentParams {
                deployment_name: Some("name".to_owned()),
                deployment_activation_time: Some(date(input)),
                data: Some(file),
                ..Default::default()
            },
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
        let task = task_api::get_task(
            &configuration(&server),
            task_api::GetTaskParams::new("t".to_owned()),
        )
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
    // an empty password is valid basic authentication; an empty user, a colon in it, are not
    b().basic_auth("demo", "").build().unwrap();
    assert!(b().basic_auth("", "demo").build().is_err(), "empty user");
    assert!(
        b().basic_auth("a:b", "c").build().is_err(),
        "colon in the user"
    );
    assert!(b().bearer_token("").build().is_err(), "empty token");
    assert!(
        b().bearer_token("a\nb").build().is_err(),
        "line break in a token"
    );
    assert!(
        b().basic_auth("a", "b").bearer_token("c").build().is_err(),
        "both"
    );
    // the configuration is immutable; the checked copies refuse the same
    let c = configuration(&server);
    assert!(c.with_basic_auth("", "x").is_err());
    assert!(c.with_basic_auth("a:b", "x").is_err());
    assert!(c.with_bearer_token("").is_err());
    assert!(c.with_bearer_token("x\r\nInjected: 1").is_err());
    assert!(c.with_timeout(Duration::ZERO).is_err());
    assert!(requests(&server).await.is_empty(), "a call went out");
    // a copy replaces the credentials of the other kind and shares the pool
    let basic = c.with_basic_auth("demo", "").unwrap();
    assert_eq!(basic.basic_user(), Some("demo"));
    let bearer = basic.with_bearer_token("tok").unwrap();
    assert!(bearer.has_bearer_token() && bearer.basic_user().is_none());
    let plain = bearer.without_credentials();
    assert!(!plain.has_bearer_token() && plain.basic_user().is_none());
    version_api::get_rest_api_version(&basic).await.unwrap();
    version_api::get_rest_api_version(&bearer).await.unwrap();
    version_api::get_rest_api_version(&plain).await.unwrap();
    let sent = requests(&server).await;
    assert_eq!(
        sent[0]
            .headers
            .get("authorization")
            .unwrap()
            .to_str()
            .unwrap(),
        "Basic ZGVtbzo="
    );
    assert_eq!(
        sent[1]
            .headers
            .get("authorization")
            .unwrap()
            .to_str()
            .unwrap(),
        "Bearer tok"
    );
    assert!(sent[2].headers.get("authorization").is_none());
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
        c.base_url(),
        "http://localhost:8080/engine-rest",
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
    let error = process_instance_api::get_process_instance(
        &configuration(&server),
        process_instance_api::GetProcessInstanceParams::new("x".to_owned()),
    )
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
    let Error::ResponseError(response) = error else {
        panic!("{error}")
    };
    // the typed body is the variant of exactly this status (a 404 is Status404)
    let Some(process_instance_api::GetProcessInstanceError::Status404(entity)) = response.entity
    else {
        panic!("{:?}", response.entity)
    };
    assert_eq!(
        entity.message,
        Some(Some("Process instance x does not exist".to_owned()))
    );
}

#[tokio::test]
async fn an_error_without_a_json_body_keeps_status_and_body() {
    let server = stub().await;
    answer(&server, 502, "text/html", "<html>Bad gateway</html>").await;
    let error = process_instance_api::get_process_instance(
        &configuration(&server),
        process_instance_api::GetProcessInstanceParams::new("x".to_owned()),
    )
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
        let error = process_instance_api::get_process_instance(
            &configuration(&server),
            process_instance_api::GetProcessInstanceParams::new("x".to_owned()),
        )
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
        // the parser's message is in the text once, its error in the field
        assert_eq!(
            text.matches(&response.source.to_string()).count(),
            1,
            "{text}"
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
            process_instance_api::DeleteProcessInstanceParams::new("p".to_owned()),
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
        let error = process_instance_api::delete_process_instance_variable(
            &c,
            process_instance_api::DeleteProcessInstanceVariableParams::new(
                id.to_owned(),
                var.to_owned(),
            ),
        )
        .await
        .unwrap_err();
        assert!(
            matches!(error, Error::PathParameter(_)),
            "{id:?} {var:?}: {error}"
        );
    }
    assert!(requests(&server).await.is_empty(), "a request went out");
    process_instance_api::delete_process_instance_variable(
        &c,
        process_instance_api::DeleteProcessInstanceVariableParams::new(
            "a/b c".to_owned(),
            "x%2E%2E?#ü/..".to_owned(),
        ),
    )
    .await
    .unwrap();
    process_instance_api::delete_process_instance_variable(
        &c,
        process_instance_api::DeleteProcessInstanceVariableParams::new(
            "%2E%2E".to_owned(),
            "..a".to_owned(),
        ),
    )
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
    let task = task_api::get_task(
        &configuration(&server),
        task_api::GetTaskParams::new("t".to_owned()),
    )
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
    process_definition_api::start_process_instance_by_key(
        &configuration(&server),
        process_definition_api::StartProcessInstanceByKeyParams {
            start_process_instance_dto: Some(dto),
            ..process_definition_api::StartProcessInstanceByKeyParams::new("k".to_owned())
        },
    )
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
    let variables = process_instance_api::get_process_instance_variables(
        &configuration(&server),
        process_instance_api::GetProcessInstanceVariablesParams::new("p".to_owned()),
    )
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
            historic_variable_instance_api::GetHistoricVariableInstancesParams {
                variable_value: Some(value),
                ..Default::default()
            },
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
        &c,
        historic_variable_instance_api::GetHistoricVariableInstancesParams::default(),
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
        Configuration::builder().build().unwrap().timeout(),
        Some(Duration::from_secs(30))
    );
    assert_eq!(
        Configuration::builder()
            .no_timeout()
            .build()
            .unwrap()
            .timeout(),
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
    let diagram = process_definition_api::get_process_definition_diagram(
        &c,
        process_definition_api::GetProcessDefinitionDiagramParams::new("d".to_owned()),
    )
    .await
    .unwrap()
    .unwrap();
    assert_eq!(diagram.bytes().await.unwrap().to_vec(), bytes);
    assert_eq!(
        task_api::get_rendered_form(&c, task_api::GetRenderedFormParams::new("t".to_owned()))
            .await
            .unwrap(),
        "<form>ü</form>"
    );
    assert_eq!(
        job_api::get_stacktrace(&c, job_api::GetStacktraceParams::new("j".to_owned()))
            .await
            .unwrap(),
        Some("java.lang.Error\n\tat x".to_owned())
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
            deployment_api::CreateDeploymentParams {
                data: Some(upload),
                ..Default::default()
            },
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
        process_instance_api::SetProcessInstanceVariableBinaryParams {
            data: Some(upload),
            value_type: Some("File".to_owned()),
            ..process_instance_api::SetProcessInstanceVariableBinaryParams::new(
                "p".to_owned(),
                "attachment".to_owned(),
            )
        },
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
    assert!(
        task_api::complete(&c, task_api::CompleteParams::new("a".to_owned()))
            .await
            .unwrap()
            .is_none()
    );
    assert_eq!(
        task_api::complete(&c, task_api::CompleteParams::new("b".to_owned()))
            .await
            .unwrap()
            .unwrap()
            .len(),
        1
    );
}

#[tokio::test]
async fn a_trailing_slash_does_not_give_a_double_slash() {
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
    // several slashes, and a path of an operation after them
    let many = Configuration::new(format!("{}///", server.uri())).unwrap();
    version_api::get_rest_api_version(&many).await.unwrap();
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
        let text = error.to_string();
        assert_eq!(
            text.matches(&r.source.to_string()).count(),
            1,
            "{what}: {text}"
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
    let error = task_api::get_task(
        &configuration(&server),
        task_api::GetTaskParams::new("t".to_owned()),
    )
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
        let list = task_api::query_tasks(&c, task_api::QueryTasksParams::default()).await;
        let map = process_instance_api::get_process_instance_variables(
            &c,
            process_instance_api::GetProcessInstanceVariablesParams::new("x".to_owned()),
        )
        .await;
        let list_of_strings = operaton_rest_client::apis::deployment_api::get_deployment_resources(
            &c,
            operaton_rest_client::apis::deployment_api::GetDeploymentResourcesParams::new(
                "x".to_owned(),
            ),
        )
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
            task_api::query_tasks(&c, task_api::QueryTasksParams::default()).await,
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
            process_instance_api::get_process_instance_variables(
                &c,
                process_instance_api::GetProcessInstanceVariablesParams::new("x".to_owned())
            )
            .await,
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
    let error = task_api::claim(
        &configuration(&server),
        task_api::ClaimParams::new("t".to_owned()),
    )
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
    task_api::claim(
        &configuration(&server),
        task_api::ClaimParams::new("t".to_owned()),
    )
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
        let binary = process_definition_api::get_process_definition_diagram_by_key(
            &c,
            process_definition_api::GetProcessDefinitionDiagramByKeyParams::new("k".to_owned()),
        )
        .await
        .unwrap_err();
        let none = task_api::claim(&c, task_api::ClaimParams::new("t".to_owned()))
            .await
            .unwrap_err();
        for error in [model.to_string(), binary.to_string(), none.to_string()] {
            assert!(
                error.contains("502") && error.contains(expected),
                "{content_type}: {error}"
            );
        }
        assert_eq!(model.body(), Some(expected));
    }
}

/// A server that answers with a head that promises more body than it sends, then closes (or stalls).
async fn cut_answer(head: &str, stall: bool) -> String {
    use tokio::io::{AsyncReadExt, AsyncWriteExt};
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let port = listener.local_addr().unwrap().port();
    let head = head.to_owned();
    tokio::spawn(async move {
        let (mut socket, _) = listener.accept().await.unwrap();
        let mut buffer = [0u8; 4096];
        let _ = socket.read(&mut buffer).await.unwrap();
        socket.write_all(head.as_bytes()).await.unwrap();
        if stall {
            tokio::time::sleep(Duration::from_secs(20)).await;
        }
    });
    format!("http://127.0.0.1:{port}")
}

#[tokio::test]
async fn the_status_of_an_error_answer_survives_a_body_that_is_cut_short() {
    for (status, stall) in [
        ("500 Internal Server Error", false),
        ("401 Unauthorized", false),
        ("302 Found", false),
        ("500 Internal Server Error", true),
    ] {
        let url = cut_answer(
            &format!("HTTP/1.1 {status}\r\nContent-Type: application/json\r\nRetry-After: 5\r\nContent-Length: 100\r\n\r\n{{\"type\":\"X\""),
            stall,
        )
        .await;
        let configuration = Configuration::builder()
            .base_url(url)
            .timeout(Duration::from_millis(700))
            .build()
            .unwrap();
        let error = version_api::get_rest_api_version(&configuration)
            .await
            .unwrap_err();
        let code: u16 = status.split(' ').next().unwrap().parse().unwrap();
        assert_eq!(
            error.status().map(|s| s.as_u16()),
            Some(code),
            "{status} stall={stall}: {error}"
        );
        assert_eq!(
            error.body(),
            Some("{\"type\":\"X\""),
            "the part that was read"
        );
        let Error::ResponseError(response) = &error else {
            panic!("{error}")
        };
        assert!(response.read_error.is_some());
        assert_eq!(response.headers.get("retry-after").unwrap(), "5");
        assert!(
            std::error::Error::source(&error).is_some(),
            "the read error is the cause"
        );
        assert!(error.to_string().contains("cut short"), "{error}");
    }
}

#[tokio::test]
async fn the_headers_of_every_error_answer_are_kept_and_not_in_its_text() {
    let server = stub().await;
    Mock::given(wiremock::matchers::any())
        .respond_with(
            ResponseTemplate::new(429)
                .insert_header("Retry-After", "5")
                .insert_header("WWW-Authenticate", "Basic realm=planted-realm")
                .insert_header("Set-Cookie", "session=planted-cookie"),
        )
        .mount(&server)
        .await;
    let error = process_instance_api::get_process_instance(
        &configuration(&server),
        process_instance_api::GetProcessInstanceParams::new("x".to_owned()),
    )
    .await
    .unwrap_err();
    let headers = error.headers().unwrap();
    assert_eq!(headers.get("retry-after").unwrap(), "5");
    assert_eq!(
        headers.get("www-authenticate").unwrap(),
        "Basic realm=planted-realm"
    );
    let text = format!("{error} {error:?}");
    assert!(
        !text.contains("planted") && text.contains("retry-after"),
        "{text}"
    );
}

#[tokio::test]
async fn the_typed_body_is_the_variant_of_the_status_never_the_first_that_fits() {
    use operaton_rest_client::apis::{
        process_instance_api::GetProcessInstanceError as E, user_api,
    };
    for (status, expected) in [(401, "Status401"), (404, "Status404"), (500, "Status500")] {
        let server = stub().await;
        answer(
            &server,
            status,
            "application/json",
            r#"{"type":"RestException","message":"m"}"#,
        )
        .await;
        let error = process_instance_api::get_process_instance(
            &configuration(&server),
            process_instance_api::GetProcessInstanceParams::new("x".to_owned()),
        )
        .await
        .unwrap_err();
        let Error::ResponseError(response) = error else {
            panic!()
        };
        let name = match response.entity {
            Some(E::Status401(_)) => "Status401",
            Some(E::Status404(_)) => "Status404",
            Some(E::Status500(_)) => "Status500",
            other => panic!("{status}: {other:?}"),
        };
        assert_eq!(name, expected);
    }
    // a status the document does not name for the operation: no typed body
    let server = stub().await;
    answer(
        &server,
        502,
        "application/json",
        r#"{"type":"RestException","message":"m"}"#,
    )
    .await;
    let error = process_instance_api::get_process_instance(
        &configuration(&server),
        process_instance_api::GetProcessInstanceParams::new("x".to_owned()),
    )
    .await
    .unwrap_err();
    let Error::ResponseError(response) = error else {
        panic!()
    };
    assert!(response.entity.is_none());
    assert_eq!(response.error_type.as_deref(), Some("RestException"));
    // the first variant of delete_user is a 403 with an untyped body, the second a 404
    let server = stub().await;
    answer(
        &server,
        404,
        "application/json",
        r#"{"type":"X","message":"m"}"#,
    )
    .await;
    let error = user_api::delete_user(
        &configuration(&server),
        user_api::DeleteUserParams::new("u".to_owned()),
    )
    .await
    .unwrap_err();
    let Error::ResponseError(response) = error else {
        panic!()
    };
    assert!(
        matches!(
            response.entity,
            Some(user_api::DeleteUserError::Status404(_))
        ),
        "{:?}",
        response.entity
    );
}

#[tokio::test]
async fn a_client_that_follows_redirects_does_not_make_a_redirected_write_succeed() {
    let target = stub().await;
    Mock::given(wiremock::matchers::any())
        .respond_with(ResponseTemplate::new(204))
        .mount(&target)
        .await;
    for code in [302, 307, 308] {
        let engine = stub().await;
        Mock::given(wiremock::matchers::any())
            .respond_with(
                ResponseTemplate::new(code)
                    .insert_header("Location", format!("{}/login", target.uri())),
            )
            .mount(&engine)
            .await;
        // the user asks for a client that follows redirects: the policy is set after the user's function
        let configuration = Configuration::builder()
            .base_url(engine.uri())
            .client_builder(|builder| builder.redirect(reqwest::redirect::Policy::limited(10)))
            .build()
            .unwrap();
        let error = task_api::complete(
            &configuration,
            task_api::CompleteParams {
                complete_task_dto: Some(
                    serde_json::from_value(json!({"variables": {"s": {"value": "S3CRET"}}}))
                        .unwrap(),
                ),
                ..task_api::CompleteParams::new("t".to_owned())
            },
        )
        .await
        .unwrap_err();
        assert_eq!(error.status().map(|s| s.as_u16()), Some(code), "{error}");
    }
    assert!(
        target.received_requests().await.unwrap().is_empty(),
        "the redirect target got the request"
    );
}

#[tokio::test]
async fn default_headers_of_the_users_client_settings_are_not_in_the_debug_form() {
    let configuration = Configuration::builder()
        .client_builder(|builder| {
            let mut headers = reqwest::header::HeaderMap::new();
            headers.insert("x-api-key", "APIKEYSECRET".parse().unwrap());
            builder.default_headers(headers)
        })
        .build()
        .unwrap();
    let text = format!(
        "{configuration:?} {:?}",
        Configuration::builder().client_builder(|b| b)
    );
    assert!(!text.contains("APIKEYSECRET"), "{text}");
    // and the header is sent
    let server = stub().await;
    answer(&server, 200, "application/json", r#"{"version":"2.2.2"}"#).await;
    let configuration = Configuration::builder()
        .base_url(server.uri())
        .client_builder(|builder| {
            let mut headers = reqwest::header::HeaderMap::new();
            headers.insert("x-api-key", "APIKEYSECRET".parse().unwrap());
            builder.default_headers(headers)
        })
        .build()
        .unwrap();
    version_api::get_rest_api_version(&configuration)
        .await
        .unwrap();
    assert_eq!(
        requests(&server).await[0].headers.get("x-api-key").unwrap(),
        "APIKEYSECRET"
    );
}

#[tokio::test]
async fn an_undocumented_204_is_nothing_not_an_error_and_not_an_empty_string() {
    let server = stub().await;
    Mock::given(wiremock::matchers::any())
        .respond_with(ResponseTemplate::new(204))
        .mount(&server)
        .await;
    let c = configuration(&server);
    assert_eq!(
        job_api::get_stacktrace(&c, job_api::GetStacktraceParams::new("j".to_owned()))
            .await
            .unwrap(),
        None
    );
    assert_eq!(
        operaton_rest_client::apis::historic_job_log_api::get_stacktrace_historic_job_log(
            &c,
            operaton_rest_client::apis::historic_job_log_api::GetStacktraceHistoricJobLogParams::new("l".to_owned())
        )
        .await
        .unwrap(),
        None
    );
    assert_eq!(
        operaton_rest_client::apis::historic_external_task_log_api::get_error_details_historic_external_task_log(
            &c,
            operaton_rest_client::apis::historic_external_task_log_api::GetErrorDetailsHistoricExternalTaskLogParams::new("l".to_owned())
        )
        .await
        .unwrap(),
        None
    );
    // a 200 with text is the text
    server.reset().await;
    answer(&server, 200, "text/plain", "java.lang.Error").await;
    assert_eq!(
        job_api::get_stacktrace(&c, job_api::GetStacktraceParams::new("j".to_owned()))
            .await
            .unwrap()
            .as_deref(),
        Some("java.lang.Error")
    );
}

#[tokio::test]
async fn an_error_before_anything_is_sent_is_not_a_connection_error() {
    let server = stub().await;
    answer(&server, 204, "application/json", "").await;
    // a date in a body that the engine's form cannot carry (an offset with seconds)
    let dto = models::JobDuedateDto {
        duedate: Some(Some(
            chrono::DateTime::from_timestamp(0, 0)
                .unwrap()
                .with_timezone(&chrono::FixedOffset::east_opt(1801).unwrap()),
        )),
        ..Default::default()
    };
    let error = job_api::set_job_duedate(
        &configuration(&server),
        job_api::SetJobDuedateParams {
            job_duedate_dto: Some(dto),
            ..job_api::SetJobDuedateParams::new("j".to_owned())
        },
    )
    .await
    .unwrap_err();
    assert!(matches!(error, Error::Request(_)), "{error:?}");
    assert!(
        error.to_string().contains("nothing was sent") && error.to_string().contains("seconds"),
        "{error}"
    );
    assert!(requests(&server).await.is_empty());
}

#[tokio::test]
async fn the_text_of_an_error_carries_the_cause_once() {
    let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
    let port = listener.local_addr().unwrap().port();
    drop(listener);
    let configuration = Configuration::new(format!("http://127.0.0.1:{port}")).unwrap();
    let error = version_api::get_rest_api_version(&configuration)
        .await
        .unwrap_err();
    let text = error.to_string().to_lowercase();
    assert!(
        text.contains("refused") || text.contains("connect"),
        "{text}"
    );
    // source() ends there: a reporter that walks the chain does not print the causes again
    assert!(std::error::Error::source(&error).is_none());
}

#[tokio::test]
async fn upload_names_are_checked_and_media_types_are_read_without_case() {
    assert!(matches!(
        Upload::from_bytes("a\r\nX: y.bpmn", "x"),
        Err(operaton_rest_client::UploadError::ControlCharacter)
    ));
    assert!(matches!(
        Upload::from_bytes("a\u{0}b", "x"),
        Err(operaton_rest_client::UploadError::ControlCharacter)
    ));
    let text = format!(
        "{:?}",
        Upload::from_bytes("big.bin", vec![7u8; 5000]).unwrap()
    );
    assert!(
        text.contains("5000 bytes") && !text.contains("7, 7"),
        "{}",
        &text[..text.len().min(200)]
    );
    let server = stub().await;
    answer(
        &server,
        200,
        "Application/JSON; charset=UTF-8",
        r#"{"version":"2.2.2"}"#,
    )
    .await;
    assert_eq!(
        serde_json::to_value(
            version_api::get_rest_api_version(&configuration(&server))
                .await
                .unwrap()
        )
        .unwrap()["version"],
        "2.2.2"
    );
}

#[test]
fn basic_credentials_debug_form_hides_the_password() {
    let auth = operaton_rest_client::BasicAuth::new("demo", "s3cr3t").unwrap();
    assert_eq!(
        format!("{auth:?}"),
        "BasicAuth { user: \"demo\", password: \"[REDACTED]\" }"
    );
}

// ---- further behaviours of the client

#[tokio::test]
async fn an_empty_binary_answer_is_an_empty_file_not_an_error() {
    let server = stub().await;
    answer(&server, 200, "image/png", "").await;
    let diagram = process_definition_api::get_process_definition_diagram(
        &configuration(&server),
        process_definition_api::GetProcessDefinitionDiagramParams::new("d".to_owned()),
    )
    .await
    .unwrap()
    .unwrap();
    assert_eq!(diagram.status().as_u16(), 200);
    assert!(diagram.bytes().await.unwrap().is_empty());
}

#[tokio::test]
async fn text_after_the_json_is_unreadable_for_every_result_shape() {
    for body in ["[]<html>", "[] []", "[]x"] {
        let server = stub().await;
        answer(&server, 200, "application/json", body).await;
        let c = configuration(&server);
        assert!(
            matches!(
                task_api::get_tasks(&c, Default::default()).await,
                Err(Error::Unreadable(_))
            ),
            "{body}: list"
        );
        let server = stub().await;
        answer(
            &server,
            200,
            "application/json",
            &format!("{{\"version\":\"1\"}}{body}"),
        )
        .await;
        assert!(
            matches!(
                version_api::get_rest_api_version(&configuration(&server)).await,
                Err(Error::Unreadable(_))
            ),
            "{body}: model"
        );
    }
}

#[tokio::test]
async fn a_date_in_an_untyped_query_parameter_goes_out_in_the_engines_form() {
    use operaton_rest_client::apis::historic_variable_instance_api as api;
    let server = stub().await;
    answer(&server, 200, "application/json", "[]").await;
    let due = date("2030-01-23T13:42:42.123987+05:30");
    api::get_historic_variable_instances(
        &configuration(&server),
        api::GetHistoricVariableInstancesParams {
            variable_value: Some(operaton_rest_client::date_value(&due).unwrap()),
            ..Default::default()
        },
    )
    .await
    .unwrap();
    let sent = requests(&server).await;
    let value = sent[0]
        .url
        .query_pairs()
        .find(|(k, _)| k == "variableValue")
        .unwrap()
        .1
        .to_string();
    assert_eq!(value, "2030-01-23T13:42:42.123+0530");
}

#[tokio::test]
async fn a_request_of_our_own_gets_no_credentials_and_no_other_origin() {
    let server = stub().await;
    answer(&server, 200, "application/json", "{}").await;
    let c = Configuration::builder()
        .base_url(server.uri())
        .bearer_token("SECRET-TOKEN")
        .build()
        .unwrap();
    c.client()
        .get(format!("{}/x", c.base_url()))
        .send()
        .await
        .unwrap();
    assert!(requests(&server).await[0]
        .headers
        .get("authorization")
        .is_none());
}

#[tokio::test]
async fn a_cut_short_success_answer_is_an_error_for_every_operation_kind() {
    let head =
        |ct: &str| format!("HTTP/1.1 200 OK\r\nContent-Type: {ct}\r\nContent-Length: 100\r\n\r\n[");
    let json = head("application/json");
    let c = |url: String| {
        Configuration::builder()
            .base_url(url)
            .timeout(Duration::from_millis(700))
            .build()
            .unwrap()
    };
    // model, list, text, void
    for stall in [false, true] {
        let url = cut_answer(&json, stall).await;
        let e = version_api::get_rest_api_version(&c(url))
            .await
            .unwrap_err();
        assert!(!matches!(e, Error::ResponseError(_)), "{e}");
        let url = cut_answer(&json, stall).await;
        assert!(task_api::get_tasks(&c(url), Default::default())
            .await
            .is_err());
        let url = cut_answer(&head("text/plain"), stall).await;
        assert!(job_api::get_stacktrace(
            &c(url),
            job_api::GetStacktraceParams::new("j".to_owned())
        )
        .await
        .is_err());
        let url = cut_answer(&head("text/plain"), stall).await;
        assert!(
            deployment_api::delete_deployment(
                &c(url),
                deployment_api::DeleteDeploymentParams::new("d".to_owned())
            )
            .await
            .is_err(),
            "void operation, stall={stall}"
        );
        // binary: the answer is the response; reading its body fails, so there is no complete result
        let url = cut_answer(&head("image/png"), stall).await;
        let response = process_definition_api::get_process_definition_diagram(
            &c(url),
            process_definition_api::GetProcessDefinitionDiagramParams::new("d".to_owned()),
        )
        .await
        .unwrap()
        .unwrap();
        assert!(response.bytes().await.is_err(), "binary, stall={stall}");
    }
}

#[tokio::test]
async fn every_public_setting_has_an_effect_on_a_request() {
    let server = stub().await;
    Mock::given(wiremock::matchers::any())
        .respond_with(
            ResponseTemplate::new(200)
                .set_body_raw(r#"{"version":"2"}"#, "application/json")
                .set_delay(Duration::from_millis(1200)),
        )
        .mount(&server)
        .await;
    let base = || Configuration::builder().base_url(server.uri());
    // timeout and no_timeout, also changed later
    let short = base().timeout(Duration::from_millis(300)).build().unwrap();
    let e = version_api::get_rest_api_version(&short).await.unwrap_err();
    assert!(matches!(&e, Error::Reqwest(r) if r.is_timeout()), "{e}");
    version_api::get_rest_api_version(&base().no_timeout().build().unwrap())
        .await
        .unwrap();
    assert!(version_api::get_rest_api_version(
        &short.with_timeout(Duration::from_millis(200)).unwrap()
    )
    .await
    .is_err());
    version_api::get_rest_api_version(&short.with_timeout(Duration::from_secs(5)).unwrap())
        .await
        .unwrap();
    // user_agent, client_builder, base_url, basic_auth, bearer_token
    let c = base()
        .user_agent("my-agent/1")
        .client_builder(|b| {
            b.default_headers(
                [(
                    reqwest::header::HeaderName::from_static("x-extra"),
                    "1".parse().unwrap(),
                )]
                .into_iter()
                .collect(),
            )
        })
        .basic_auth("u", "p")
        .timeout(Duration::from_secs(5))
        .build()
        .unwrap();
    version_api::get_rest_api_version(&c).await.unwrap();
    version_api::get_rest_api_version(&c.with_bearer_token("t").unwrap())
        .await
        .unwrap();
    let sent = requests(&server).await;
    let last = &sent[sent.len() - 2];
    assert_eq!(last.headers.get("user-agent").unwrap(), "my-agent/1");
    assert_eq!(last.headers.get("x-extra").unwrap(), "1");
    assert_eq!(last.headers.get("authorization").unwrap(), "Basic dTpw");
    let copy = &sent[sent.len() - 1];
    assert_eq!(copy.headers.get("authorization").unwrap(), "Bearer t");
    assert_eq!(
        copy.headers.get("user-agent").unwrap(),
        "my-agent/1",
        "the copy keeps the settings"
    );
}

#[tokio::test]
async fn a_model_that_holds_a_secret_model_does_not_show_it_either() {
    let user: models::UserDto = serde_json::from_value(json!({
        "profile": {"id": "u", "firstName": "A"},
        "credentials": {"password": "NESTED-SECRET", "authenticatedUserPassword": "NESTED-SECRET-2"}
    }))
    .unwrap();
    // the model really holds the secret ...
    assert!(serde_json::to_string(&user)
        .unwrap()
        .contains("NESTED-SECRET"));
    // ... and no text form of it shows it
    for text in [
        format!("{user:?}"),
        format!("{user:#?}"),
        format!("{:?}", vec![user.clone()]),
        format!("{:?}", Some(&user)),
    ] {
        assert!(!text.contains("NESTED-SECRET"), "{text}");
    }
    // every model file that names a secret model is this one (a new one would have to be added)
    let mut holders = vec![];
    for entry in
        std::fs::read_dir(concat!(env!("CARGO_MANIFEST_DIR"), "/src/output/models")).unwrap()
    {
        let path = entry.unwrap().path();
        let text = std::fs::read_to_string(&path).unwrap();
        let name = path.file_name().unwrap().to_string_lossy().to_string();
        if name != "mod.rs"
            && !name.contains("credentials")
            && !name.contains("password_policy_request")
            && [
                "UserCredentialsDto",
                "BasicUserCredentialsDto",
                "PasswordPolicyRequestDto",
            ]
            .iter()
            .any(|m| text.contains(m))
        {
            holders.push(name);
        }
    }
    assert_eq!(holders, ["user_dto.rs"]);
}

#[tokio::test]
async fn an_unusable_charset_never_costs_the_status() {
    for charset in ["hex", "utf-7", "no-such-charset", "\"\""] {
        let server = stub().await;
        answer(
            &server,
            502,
            &format!("text/html; charset={charset}"),
            "<h1>Bad Gateway</h1>",
        )
        .await;
        let e = version_api::get_rest_api_version(&configuration(&server))
            .await
            .unwrap_err();
        assert_eq!(e.status().map(|s| s.as_u16()), Some(502), "{charset}: {e}");
        assert!(matches!(e, Error::ResponseError(_)));
        let server = stub().await;
        answer(
            &server,
            200,
            &format!("application/json; charset={charset}"),
            r#"{"version":"1"}"#,
        )
        .await;
        let e = version_api::get_rest_api_version(&configuration(&server)).await;
        assert!(
            matches!(e, Err(Error::Unreadable(_))) || e.is_ok(),
            "{charset}"
        );
        // a binary answer with a bad charset is still the response
        let server = stub().await;
        answer(&server, 500, &format!("image/png; charset={charset}"), "x").await;
        let e = process_definition_api::get_process_definition_diagram(
            &configuration(&server),
            process_definition_api::GetProcessDefinitionDiagramParams::new("d".to_owned()),
        )
        .await
        .unwrap_err();
        assert_eq!(e.status().map(|s| s.as_u16()), Some(500), "{charset}");
    }
}

#[tokio::test]
async fn the_configurations_credentials_win_over_a_default_authorization_header() {
    let server = stub().await;
    answer(&server, 200, "application/json", r#"{"version":"1"}"#).await;
    let c = Configuration::builder()
        .base_url(server.uri())
        .client_builder(|b| {
            b.default_headers(
                [(
                    reqwest::header::AUTHORIZATION,
                    "Bearer FROM-DEFAULT".parse().unwrap(),
                )]
                .into_iter()
                .collect(),
            )
        })
        .bearer_token("FROM-CONFIGURATION")
        .build()
        .unwrap();
    version_api::get_rest_api_version(&c).await.unwrap();
    // without credentials in the configuration the default header of the user's own settings is sent
    version_api::get_rest_api_version(&c.without_credentials())
        .await
        .unwrap();
    let sent = requests(&server).await;
    assert_eq!(
        sent[0].headers.get("authorization").unwrap(),
        "Bearer FROM-CONFIGURATION"
    );
    assert_eq!(
        sent[1].headers.get("authorization").unwrap(),
        "Bearer FROM-DEFAULT"
    );
}

// ---- the second review: the answers that cannot be read, upload names, base URL, header settings

#[tokio::test]
async fn a_timeout_while_a_success_body_is_read_is_still_a_timeout() {
    let url = cut_answer(
        "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nX-Correlation-Id: abc\r\nContent-Length: 100\r\n\r\n{",
        true,
    )
    .await;
    let configuration = Configuration::builder()
        .base_url(url)
        .timeout(Duration::from_millis(500))
        .build()
        .unwrap();
    let error = version_api::get_rest_api_version(&configuration)
        .await
        .unwrap_err();
    assert!(error.is_timeout(), "{error}");
    let Error::Unreadable(unreadable) = &error else {
        panic!("{error}")
    };
    assert!(unreadable.read_error.as_ref().unwrap().is_timeout());
    assert_eq!(unreadable.body, "{");
    assert_eq!(error.status().map(|s| s.as_u16()), Some(200));
    // the reason is in the text once, the causes below it are the chain of source()
    let text = error.to_string();
    assert!(
        text.contains("timed out") && text.matches("timed out").count() == 1,
        "{text}"
    );
    // the headers are readable and not in the text or Debug form
    assert_eq!(
        error.headers().unwrap().get("x-correlation-id").unwrap(),
        "abc"
    );
    assert!(!format!("{error} {error:?}").contains("abc"));
    // a timeout while the status line was awaited, and while an error body was read, are timeouts too
    let url = cut_answer("", true).await;
    let c = Configuration::builder()
        .base_url(url)
        .timeout(Duration::from_millis(300))
        .build()
        .unwrap();
    assert!(version_api::get_rest_api_version(&c)
        .await
        .unwrap_err()
        .is_timeout());
    let url = cut_answer(
        "HTTP/1.1 500 Internal Server Error\r\nContent-Length: 100\r\n\r\n{",
        true,
    )
    .await;
    let c = Configuration::builder()
        .base_url(url)
        .timeout(Duration::from_millis(500))
        .build()
        .unwrap();
    let error = version_api::get_rest_api_version(&c).await.unwrap_err();
    assert!(
        error.is_timeout() && error.status().map(|s| s.as_u16()) == Some(500),
        "{error}"
    );
    assert!(
        !version_api::get_rest_api_version(&configuration_for_status(500).await)
            .await
            .unwrap_err()
            .is_timeout()
    );
}

async fn configuration_for_status(status: u16) -> Configuration {
    let server = Box::leak(Box::new(stub().await));
    answer(server, status, "application/json", "{}").await;
    configuration(server)
}

#[tokio::test]
async fn the_cause_of_a_cut_short_error_answer_is_not_printed_twice() {
    let url = cut_answer(
        "HTTP/1.1 500 Internal Server Error\r\nContent-Length: 100\r\n\r\n{",
        false,
    )
    .await;
    let c = Configuration::builder()
        .base_url(url)
        .timeout(Duration::from_secs(2))
        .build()
        .unwrap();
    let error = version_api::get_rest_api_version(&c).await.unwrap_err();
    // what a reporter prints: the text and then every source
    let mut printed = error.to_string();
    let mut cause = std::error::Error::source(&error);
    while let Some(c) = cause {
        printed.push_str(&format!(" <- {c}"));
        cause = c.source();
    }
    let top = match &error {
        Error::ResponseError(r) => r.read_error.as_ref().unwrap().to_string(),
        other => panic!("{other}"),
    };
    assert_eq!(printed.matches(&top).count(), 1, "{printed}");
}

#[tokio::test]
async fn a_json_array_is_not_a_model_and_not_a_typed_error_body() {
    for body in ["[]", r#"["x"]"#, r#""text""#, "7", "null", "true"] {
        let server = stub().await;
        answer(&server, 200, "application/json", body).await;
        let c = configuration(&server);
        assert!(
            matches!(
                version_api::get_rest_api_version(&c).await,
                Err(Error::Unreadable(_))
            ),
            "{body}"
        );
        assert!(matches!(
            process_instance_api::get_process_instance(
                &c,
                process_instance_api::GetProcessInstanceParams::new("x".to_owned())
            )
            .await,
            Err(Error::Unreadable(_))
        ));
    }
    // a list is still a list
    let server = stub().await;
    answer(&server, 200, "application/json", "[]").await;
    assert!(
        task_api::get_tasks(&configuration(&server), Default::default())
            .await
            .unwrap()
            .is_empty()
    );
    // an error answer whose body is an array has no typed body
    let server = stub().await;
    answer(&server, 404, "application/json", r#"["x"]"#).await;
    let error = process_instance_api::get_process_instance(
        &configuration(&server),
        process_instance_api::GetProcessInstanceParams::new("x".to_owned()),
    )
    .await
    .unwrap_err();
    let Error::ResponseError(response) = error else {
        panic!()
    };
    assert!(response.entity.is_none() && response.error_type.is_none());
}

#[tokio::test]
async fn an_engine_message_that_looks_like_a_date_stays_text() {
    let server = stub().await;
    answer(
        &server,
        400,
        "application/json",
        r#"{"type":"InvalidRequestException","message":"2030-01-23T13:42:42.000+0200"}"#,
    )
    .await;
    let error = process_instance_api::get_process_instance(
        &configuration(&server),
        process_instance_api::GetProcessInstanceParams::new("x".to_owned()),
    )
    .await
    .unwrap_err();
    assert_eq!(error.engine_message(), Some("2030-01-23T13:42:42.000+0200"));
    assert!(
        error
            .to_string()
            .ends_with("InvalidRequestException: 2030-01-23T13:42:42.000+0200"),
        "{error}"
    );
    let server = stub().await;
    answer(
        &server,
        404,
        "application/json",
        r#"{"type":"X","message":"2030-01-23T13:42:42.000+0200"}"#,
    )
    .await;
    let error = process_instance_api::get_process_instance(
        &configuration(&server),
        process_instance_api::GetProcessInstanceParams::new("x".to_owned()),
    )
    .await
    .unwrap_err();
    let Error::ResponseError(response) = error else {
        panic!()
    };
    let Some(process_instance_api::GetProcessInstanceError::Status404(entity)) = response.entity
    else {
        panic!()
    };
    assert_eq!(
        entity.message,
        Some(Some("2030-01-23T13:42:42.000+0200".to_owned()))
    );
}

#[tokio::test]
async fn doubles_arrive_exactly() {
    for text in [
        "907.3038322028689",
        "0.9046212365765801",
        "1e22",
        "5e-324",
        "0.1",
        "123456789.12345678",
    ] {
        let server = stub().await;
        answer(
            &server,
            200,
            "application/json",
            &format!(r#"{{"x":{{"value":{text},"type":"Double"}}}}"#),
        )
        .await;
        let variables = process_instance_api::get_process_instance_variables(
            &configuration(&server),
            process_instance_api::GetProcessInstanceVariablesParams::new("i".to_owned()),
        )
        .await
        .unwrap();
        let read = variables["x"]
            .value
            .clone()
            .flatten()
            .unwrap()
            .as_f64()
            .unwrap();
        assert_eq!(read, text.parse::<f64>().unwrap(), "{text}");
        assert_eq!(read.to_bits(), text.parse::<f64>().unwrap().to_bits());
        // and written back, it reads as the same number
        let written: Value =
            serde_json::from_str(&serde_json::to_string(&variables["x"]).unwrap()).unwrap();
        assert_eq!(written["value"].as_f64().unwrap().to_bits(), read.to_bits());
    }
}

#[test]
fn upload_names_the_engine_would_change_are_refused() {
    use operaton_rest_client::UploadError;
    for name in [" lead.txt", "trail.txt ", "   "] {
        assert!(
            matches!(
                Upload::from_bytes(name, "x"),
                Err(UploadError::EdgeWhitespace)
            ),
            "{name:?}"
        );
    }
    for name in [
        "=?UTF-8?Q?a=20b?=.bpmn",
        "=?UTF-8?B?YWJj?=",
        "=?UTF-8?Q?a?b=20c?=.bpmn",
        "x =?UTF-8?Q?a?=.bpmn",
        "=?UTF-32?B?AAAAYQ==?=.bpmn",
        "=?IBM037?Q?=81?=",
        "=?x-MacRoman?q?a?=",
        "=?CESU-8?b?YQ==?=",
        "=?no-such-charset?Q?a?=.bpmn",
        // the engine decodes this one (stored as `a?b`): a Unicode space is no white space
        "=?UTF-8?Q?a\u{a0}b?=",
        "=?UTF-8?Q?a\u{3000}b?=.bpmn",
    ] {
        assert!(
            matches!(Upload::from_bytes(name, "x"), Err(UploadError::EncodedWord)),
            "{name:?}"
        );
    }
    for name in ["a\"b", "trailing\\", "a\\b", "q\"."] {
        assert!(
            matches!(
                Upload::from_bytes(name, "x"),
                Err(UploadError::QuoteOrBackslash)
            ),
            "{name:?}"
        );
    }
    for name in [
        "a b.bpmn",
        "prüfung €.bpmn",
        "a/b;c.bpmn",
        "100%22.bpmn",
        "it''s.bpmn",
        "a=b.bpmn",
        // the engine keeps these unchanged: only ASCII white space is cut off or separates words
        "\u{a0}x.txt",
        "x.txt\u{a0}",
        "\u{3000}x.txt",
        "x.txt\u{2003}",
        "a\u{a0}=?UTF-8?Q?b?=.txt",
    ] {
        Upload::from_bytes(name, "x").unwrap_or_else(|e| panic!("{name:?}: {e}"));
    }
}

#[test]
fn a_base_url_that_the_parser_would_clean_up_is_refused() {
    for url in [
        "http://h/r ",
        " http://h/r",
        "http://h/r/\n",
        "http://h/r\\",
        "http://h\\r",
        "http://h/r\t/x",
        "http://h/r\u{0}",
    ] {
        assert!(Configuration::new(url).is_err(), "{url:?}");
    }
    assert_eq!(
        Configuration::new("http://h/r//").unwrap().base_url(),
        "http://h/r"
    );
}

#[tokio::test]
async fn a_charset_that_maps_to_the_replacement_encoding_does_not_cost_the_body() {
    for charset in ["iso-2022-kr", "hz-gb-2312", "replacement"] {
        let server = stub().await;
        answer(
            &server,
            502,
            &format!("text/plain; charset={charset}"),
            "Bad Gateway",
        )
        .await;
        let error = version_api::get_rest_api_version(&configuration(&server))
            .await
            .unwrap_err();
        assert_eq!(error.body(), Some("Bad Gateway"), "{charset}");
    }
}

/// A server that records the bytes of the first request it gets and answers 200 with a version.
async fn capture() -> (String, tokio::sync::oneshot::Receiver<Vec<u8>>) {
    use tokio::io::{AsyncReadExt, AsyncWriteExt};
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let port = listener.local_addr().unwrap().port();
    let (sender, receiver) = tokio::sync::oneshot::channel();
    tokio::spawn(async move {
        let (mut socket, _) = listener.accept().await.unwrap();
        let mut request = Vec::new();
        let mut buffer = [0u8; 4096];
        while !request.windows(4).any(|w| w == b"\r\n\r\n") {
            let n = socket.read(&mut buffer).await.unwrap();
            request.extend_from_slice(&buffer[..n]);
        }
        let body = r#"{"version":"2"}"#;
        socket
            .write_all(
                format!("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\n\r\n{body}", body.len())
                    .as_bytes(),
            )
            .await
            .unwrap();
        let _ = sender.send(request);
    });
    (format!("http://127.0.0.1:{port}"), receiver)
}

#[tokio::test]
async fn the_user_agent_is_checked_by_name_and_arrives_byte_for_byte() {
    for bad in [
        "a\r\nX-Injected: 1",
        "a\nb",
        "ü",
        " x",
        "x ",
        "\tx",
        "a\u{7f}b",
        "a\u{0}b",
    ] {
        let error = Configuration::builder()
            .user_agent(bad)
            .build()
            .unwrap_err();
        assert!(error.to_string().contains("user_agent"), "{bad:?}: {error}");
    }
    // what works on the wire is not refused: a tab inside
    let agent = "my-app/1.2 (+https://example.org; a=b) !#$%&'*+-.^_`|~\tend";
    let (url, request) = capture().await;
    let configuration = Configuration::builder()
        .base_url(url)
        .user_agent(agent)
        .build()
        .unwrap();
    version_api::get_rest_api_version(&configuration)
        .await
        .unwrap();
    let request = String::from_utf8(request.await.unwrap()).unwrap();
    let headers: Vec<&str> = request.lines().collect();
    assert!(
        headers.contains(&format!("user-agent: {agent}").as_str()),
        "{request}"
    );
    assert_eq!(
        headers
            .iter()
            .filter(|l| l.to_lowercase().starts_with("user-agent:"))
            .count(),
        1
    );
    assert!(!request.contains("X-Injected"));
}

#[tokio::test]
async fn the_clients_of_a_configuration_for_requests_of_our_own() {
    // default headers of client_builder are sent by client() to any host, and client() has the deadline of client_builder only
    let (url, request) = capture().await;
    let configuration = Configuration::builder()
        .base_url("http://127.0.0.1:9")
        .client_builder(|b| {
            b.default_headers(
                [(
                    reqwest::header::HeaderName::from_static("x-api-key"),
                    "KEY".parse().unwrap(),
                )]
                .into_iter()
                .collect(),
            )
        })
        .timeout(Duration::from_millis(200))
        .bearer_token("T")
        .build()
        .unwrap();
    configuration
        .client()
        .get(format!("{url}/x"))
        .send()
        .await
        .unwrap();
    let request = String::from_utf8(request.await.unwrap())
        .unwrap()
        .to_lowercase();
    assert!(request.contains("x-api-key: key"), "{request}");
    assert!(
        !request.contains("authorization") && !request.contains("bearer"),
        "{request}"
    );
    let server = stub().await;
    Mock::given(wiremock::matchers::any())
        .respond_with(ResponseTemplate::new(200).set_delay(Duration::from_millis(900)))
        .mount(&server)
        .await;
    let configuration = Configuration::builder()
        .base_url(server.uri())
        .timeout(Duration::from_millis(200))
        .build()
        .unwrap();
    // the configuration's deadline applies to the calls of the crate ...
    assert!(version_api::get_rest_api_version(&configuration)
        .await
        .unwrap_err()
        .is_timeout());
    // ... not to a request of our own, until it sets one
    assert_eq!(
        configuration
            .client()
            .get(server.uri())
            .send()
            .await
            .unwrap()
            .status()
            .as_u16(),
        200
    );
    assert!(configuration
        .client()
        .get(server.uri())
        .timeout(Duration::from_millis(200))
        .send()
        .await
        .unwrap_err()
        .is_timeout());
}

#[tokio::test]
async fn a_timeout_or_user_agent_set_in_client_builder_has_no_effect() {
    let server = stub().await;
    Mock::given(wiremock::matchers::any())
        .respond_with(
            ResponseTemplate::new(200)
                .set_body_raw(r#"{"version":"2"}"#, "application/json")
                .set_delay(Duration::from_millis(700)),
        )
        .mount(&server)
        .await;
    let configuration = Configuration::builder()
        .base_url(server.uri())
        .client_builder(|b| {
            b.timeout(Duration::from_millis(200))
                .user_agent("from-builder")
        })
        .build()
        .unwrap();
    version_api::get_rest_api_version(&configuration)
        .await
        .unwrap();
    let sent = requests(&server).await;
    assert!(sent[0]
        .headers
        .get("user-agent")
        .unwrap()
        .to_str()
        .unwrap()
        .starts_with("operaton-rest-client/"));
}

#[tokio::test]
async fn after_no_timeout_the_timeout_of_client_builder_applies_to_calls_and_own_requests() {
    let server = stub().await;
    Mock::given(wiremock::matchers::any())
        .respond_with(
            ResponseTemplate::new(200)
                .set_body_raw(r#"{"version":"2"}"#, "application/json")
                .set_delay(Duration::from_millis(1500)),
        )
        .mount(&server)
        .await;
    let configuration = Configuration::builder()
        .base_url(server.uri())
        .no_timeout()
        .client_builder(|b| b.timeout(Duration::from_millis(300)))
        .build()
        .unwrap();
    let started = std::time::Instant::now();
    let error = version_api::get_rest_api_version(&configuration)
        .await
        .unwrap_err();
    assert!(error.is_timeout(), "{error}");
    assert!(started.elapsed() < Duration::from_millis(1200));
    let own = configuration.client().get(server.uri()).send().await;
    assert!(
        own.unwrap_err().is_timeout(),
        "an own request ends by the same timeout"
    );
    // without one in client_builder an own request has no deadline of its own
    let plain = Configuration::builder()
        .base_url(server.uri())
        .timeout(Duration::from_millis(300))
        .build()
        .unwrap();
    plain.client().get(server.uri()).send().await.unwrap();
}

#[tokio::test]
async fn an_unreadable_success_answer_keeps_its_headers() {
    let server = stub().await;
    Mock::given(wiremock::matchers::any())
        .respond_with(
            ResponseTemplate::new(200)
                .insert_header("X-Request-Id", "req-42")
                .insert_header("Set-Cookie", "session=planted-cookie")
                .set_body_raw("<html>login</html>", "text/html"),
        )
        .mount(&server)
        .await;
    let error = deployment_api::delete_deployment(
        &configuration(&server),
        deployment_api::DeleteDeploymentParams::new("d".to_owned()),
    )
    .await
    .unwrap_err();
    assert_eq!(
        error.headers().unwrap().get("x-request-id").unwrap(),
        "req-42"
    );
    let text = format!("{error} {error:?}");
    assert!(
        !text.contains("planted") && !text.contains("req-42") && text.contains("set-cookie"),
        "{text}"
    );
    // a model operation that cannot be read has them too
    let error = version_api::get_rest_api_version(&configuration(&server))
        .await
        .unwrap_err();
    assert_eq!(
        error.headers().unwrap().get("x-request-id").unwrap(),
        "req-42"
    );
}

/// A server that answers every request on every connection with the given status line.
async fn raw_status_server(status_line: &'static str) -> String {
    use tokio::io::{AsyncReadExt, AsyncWriteExt};
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let port = listener.local_addr().unwrap().port();
    tokio::spawn(async move {
        loop {
            let (mut socket, _) = listener.accept().await.unwrap();
            tokio::spawn(async move {
                let mut request = Vec::new();
                let mut buffer = [0u8; 4096];
                while !request.windows(4).any(|w| w == b"\r\n\r\n") {
                    match socket.read(&mut buffer).await {
                        Ok(0) | Err(_) => return,
                        Ok(n) => request.extend_from_slice(&buffer[..n]),
                    }
                }
                let body = r#"{"version":"2.2.2"}"#;
                let _ = socket
                    .write_all(
                        format!("HTTP/1.1 {status_line}\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}", body.len())
                            .as_bytes(),
                    )
                    .await;
            });
        }
    });
    format!("http://127.0.0.1:{port}")
}

#[tokio::test]
async fn every_status_outside_2xx_is_an_error_whatever_the_kind_of_operation() {
    for status in [
        "101 Switching Protocols",
        "600 Odd",
        "999 Odd",
        "304 Not Modified",
    ] {
        let url = raw_status_server(status).await;
        let configuration = Configuration::new(url).unwrap();
        let code: u16 = status[..3].parse().unwrap();
        // a model
        let model = version_api::get_rest_api_version(&configuration).await;
        // no content
        let none = process_instance_api::delete_process_instance(
            &configuration,
            process_instance_api::DeleteProcessInstanceParams::new("x".to_owned()),
        )
        .await;
        // the raw response
        let raw = process_definition_api::get_process_definition_diagram(
            &configuration,
            process_definition_api::GetProcessDefinitionDiagramParams::new("x".to_owned()),
        )
        .await;
        for (kind, status_seen) in [
            ("model", model.err().map(|e| e.status())),
            ("no content", none.err().map(|e| e.status())),
            ("raw", raw.err().map(|e| e.status())),
        ] {
            assert_eq!(
                status_seen.map(|s| s.map(|s| s.as_u16())),
                Some(Some(code)),
                "{kind} with {status}"
            );
        }
    }
}

/// What a reporter prints: the text, then every source.
fn printed<E: std::error::Error>(error: &E) -> String {
    let mut printed = error.to_string();
    let mut cause = error.source();
    while let Some(c) = cause {
        printed.push_str(&format!(" <- {c}"));
        cause = c.source();
    }
    printed
}

#[tokio::test]
async fn no_variant_prints_the_message_of_its_cause_twice() {
    // Serde, Io, Upload, Configuration: the message of the cause is in the text once
    let serde = serde_json::from_str::<i32>("x").unwrap_err();
    let io = std::io::Error::other("disk on fire");
    let configuration = Configuration::new("").unwrap_err();
    let missing = Upload::from_path("/nonexistent-dir/x.bin")
        .await
        .unwrap_err();
    let missing_message = match &missing {
        operaton_rest_client::UploadError::Io(e) => e.to_string(),
        other => panic!("{other}"),
    };
    let causes = [
        (serde.to_string(), Error::<()>::Serde(serde)),
        (io.to_string(), Error::<()>::Io(io)),
        (missing_message, Error::<()>::Upload(missing)),
        (
            configuration.to_string(),
            Error::<()>::Configuration(configuration),
        ),
    ];
    for (message, error) in causes {
        let text = printed(&error);
        assert_eq!(text.matches(&message).count(), 1, "{text}");
    }
    // an answer that cannot be read: the parser's message is in the text once
    let server = stub().await;
    answer(&server, 200, "application/json", "{").await;
    let error = version_api::get_rest_api_version(&configuration_for(&server))
        .await
        .unwrap_err();
    let Error::Unreadable(unreadable) = &error else {
        panic!("{error}")
    };
    let parser = unreadable.source.to_string();
    let text = printed(&error);
    assert_eq!(text.matches(&parser).count(), 1, "{text}");
    // a path parameter
    let error = process_instance_api::delete_process_instance(
        &configuration_for(&server),
        process_instance_api::DeleteProcessInstanceParams::new(String::new()),
    )
    .await
    .unwrap_err();
    let text = printed(&error);
    assert_eq!(text.matches("is empty").count(), 1, "{text}");
}

fn configuration_for(server: &MockServer) -> Configuration {
    configuration(server)
}

fn default_header(name: &'static str, value: &[u8]) -> reqwest::header::HeaderMap {
    [(
        reqwest::header::HeaderName::from_static(name),
        reqwest::header::HeaderValue::from_bytes(value).unwrap(),
    )]
    .into_iter()
    .collect()
}

fn header_lines(request: &[u8]) -> Vec<String> {
    let end = request
        .windows(4)
        .position(|w| w == b"\r\n\r\n")
        .unwrap_or(request.len());
    request[..end]
        .split(|b| *b == b'\n')
        .map(|line| {
            String::from_utf8_lossy(line)
                .trim_end_matches('\r')
                .to_lowercase()
        })
        .collect()
}

#[tokio::test]
async fn a_default_content_type_does_not_damage_a_json_or_a_multipart_body() {
    for default in [
        "application/json",
        "text/plain",
        "application/x-www-form-urlencoded",
    ] {
        // a multipart operation still goes out as multipart with its boundary
        let (url, request) = capture().await;
        let configuration = Configuration::builder()
            .base_url(url)
            .client_builder(move |b| {
                b.default_headers(default_header("content-type", default.as_bytes()))
            })
            .build()
            .unwrap();
        let _ = deployment_api::create_deployment(
            &configuration,
            deployment_api::CreateDeploymentParams {
                data: Some(Upload::from_bytes("a.bpmn", "<x/>").unwrap()),
                ..Default::default()
            },
        )
        .await;
        let lines = header_lines(&request.await.unwrap());
        let types: Vec<_> = lines
            .iter()
            .filter(|l| l.starts_with("content-type:"))
            .collect();
        assert_eq!(types.len(), 1, "{default}: {lines:?}");
        assert!(
            types[0].starts_with("content-type: multipart/form-data; boundary="),
            "{default}: {types:?}"
        );
        // a JSON operation still goes out as JSON
        let (url, request) = capture().await;
        let configuration = Configuration::builder()
            .base_url(url)
            .client_builder(move |b| {
                b.default_headers(default_header("content-type", default.as_bytes()))
            })
            .build()
            .unwrap();
        let _ = task_api::complete(
            &configuration,
            task_api::CompleteParams::new("t".to_owned()),
        )
        .await;
        let lines = header_lines(&request.await.unwrap());
        let types: Vec<_> = lines
            .iter()
            .filter(|l| l.starts_with("content-type:"))
            .collect();
        assert_eq!(types.len(), 1, "{default}: {lines:?}");
        assert_eq!(types[0], "content-type: application/json", "{default}");
    }
}

#[tokio::test]
async fn a_header_value_outside_ascii_arrives_as_the_bytes_that_were_given_or_is_refused() {
    // the client sets no header from text outside ASCII itself: the user agent is refused by name
    // (see the user agent test) and basic credentials are base64 of UTF-8; a default header of
    // client_builder goes out with exactly the bytes of its HeaderValue (here UTF-8), never as `?`
    let (url, request) = capture().await;
    let configuration = Configuration::builder()
        .base_url(url)
        .client_builder(|b| b.default_headers(default_header("x-owner", "Müller".as_bytes())))
        .build()
        .unwrap();
    version_api::get_rest_api_version(&configuration)
        .await
        .unwrap();
    let request = request.await.unwrap();
    let wanted = "x-owner: Müller".as_bytes();
    assert!(
        request.windows(wanted.len()).any(|w| w == wanted),
        "{}",
        String::from_utf8_lossy(&request)
    );
    assert!(!String::from_utf8_lossy(&request).contains("M?ller"));
    assert!(Configuration::builder()
        .base_url("http://h")
        .user_agent("Müller")
        .build()
        .is_err());
    assert!(Configuration::builder()
        .base_url("http://h")
        .basic_auth("Müller", "pä€")
        .build()
        .is_ok());
}

#[tokio::test]
async fn messages_about_a_url_show_no_user_info_and_no_query() {
    for url in [
        "http://user:secret-pw@127.0.0.1:9/r",
        "http://127.0.0.1:9/r?token=secret-q",
        "http://127.0.0.1:9/r#secret-f",
    ] {
        let message = Configuration::new(url).unwrap_err().to_string();
        for secret in ["secret", "user:"] {
            assert!(!message.contains(secret), "{url}: {message}");
        }
    }
    let closed = {
        let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        listener.local_addr().unwrap().port()
    };
    let configuration = Configuration::new(format!("http://127.0.0.1:{closed}")).unwrap();
    let params = || task_api::GetTasksParams {
        assignee: Some("secret-assignee".to_owned()),
        ..Default::default()
    };
    let error = task_api::get_tasks(&configuration, params())
        .await
        .unwrap_err();
    let shown = format!("{error} {error:?}");
    assert!(!shown.contains("secret-assignee"), "{shown}");
    // an answer that cannot be read
    let server = stub().await;
    answer(&server, 200, "application/json", "{").await;
    let error = task_api::get_tasks(&Configuration::new(server.uri()).unwrap(), params())
        .await
        .unwrap_err();
    let shown = format!("{error} {error:?}");
    assert!(!shown.contains("secret-assignee"), "{shown}");
    let Error::Unreadable(unreadable) = &error else {
        panic!("{error}")
    };
    assert!(unreadable.url.ends_with("/task"), "{}", unreadable.url);
    // a body that ends early
    let url = cut_answer("HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\n{", false).await;
    let error = task_api::get_tasks(&Configuration::new(url).unwrap(), params())
        .await
        .unwrap_err();
    let shown = format!("{error} {error:?}");
    assert!(!shown.contains("secret-assignee"), "{shown}");
}

#[tokio::test]
async fn an_array_is_refused_where_a_nested_model_is_due() {
    let server = stub().await;
    let c = configuration(&server);
    // a list of models: `[[]]` is not a list with one empty model
    for (body, what) in [("[[]]", "list item"), ("[{},[]]", "second list item")] {
        server.reset().await;
        answer(&server, 200, "application/json", body).await;
        assert!(
            matches!(
                process_instance_api::get_process_instances(&c, Default::default()).await,
                Err(Error::Unreadable(_))
            ),
            "{what}"
        );
        assert!(
            matches!(
                deployment_api::get_deployments(&c, Default::default()).await,
                Err(Error::Unreadable(_))
            ),
            "{what}"
        );
    }
    // a map of models
    server.reset().await;
    answer(
        &server,
        200,
        "application/json",
        r#"{"id":"d","deployedProcessDefinitions":{"a":[]}}"#,
    )
    .await;
    assert!(matches!(
        deployment_api::create_deployment(&c, Default::default()).await,
        Err(Error::Unreadable(_))
    ));
    // a model in a field of a model
    server.reset().await;
    answer(
        &server,
        200,
        "application/json",
        r#"{"operatonFormRef":[]}"#,
    )
    .await;
    assert!(matches!(
        task_api::get_task(&c, task_api::GetTaskParams::new("t".to_owned())).await,
        Err(Error::Unreadable(_))
    ));
    // objects, an empty list and a null still read
    server.reset().await;
    answer(&server, 200, "application/json", r#"[{},{}]"#).await;
    assert_eq!(
        process_instance_api::get_process_instances(&c, Default::default())
            .await
            .unwrap()
            .len(),
        2
    );
    server.reset().await;
    answer(&server, 200, "application/json", "[]").await;
    assert!(deployment_api::get_deployments(&c, Default::default())
        .await
        .unwrap()
        .is_empty());
    server.reset().await;
    answer(
        &server,
        200,
        "application/json",
        r#"{"operatonFormRef":{"key":"k"},"id":"t"}"#,
    )
    .await;
    let task = task_api::get_task(&c, task_api::GetTaskParams::new("t".to_owned()))
        .await
        .unwrap();
    assert_eq!(
        task.operaton_form_ref.unwrap().key,
        Some(Some("k".to_owned()))
    );
}

#[tokio::test]
async fn header_names_of_an_answer_are_looked_up_without_regard_to_case_also_on_an_error() {
    let server = stub().await;
    for (status, body, content_type) in [
        (503, "{}", "application/json"),
        (200, "<html>", "text/html"),
        (302, "", "text/plain"),
    ] {
        server.reset().await;
        Mock::given(wiremock::matchers::any())
            .respond_with(
                ResponseTemplate::new(status)
                    .insert_header("RETRY-after", "17")
                    .insert_header("x-Request-ID", "abc")
                    .set_body_raw(body.as_bytes().to_vec(), content_type),
            )
            .mount(&server)
            .await;
        let error = version_api::get_rest_api_version(&configuration(&server))
            .await
            .unwrap_err();
        let headers = error.headers().unwrap();
        for name in ["retry-after", "Retry-After", "RETRY-AFTER", "rEtRy-AfTeR"] {
            assert_eq!(headers.get(name).unwrap(), "17", "{status}: {name}");
        }
        for name in ["x-request-id", "X-Request-Id", "X-REQUEST-ID"] {
            assert_eq!(headers.get(name).unwrap(), "abc", "{status}: {name}");
        }
    }
}

#[tokio::test]
async fn a_token_cleared_while_calls_run_never_goes_out_as_an_empty_bearer() {
    let server = stub().await;
    answer(&server, 200, "application/json", r#"{"version":"2"}"#).await;
    let with_token = Configuration::builder()
        .base_url(server.uri())
        .bearer_token("tok-1")
        .build()
        .unwrap();
    let mut calls = Vec::new();
    for round in 0..40 {
        let configuration = with_token.clone();
        calls.push(tokio::spawn(async move {
            version_api::get_rest_api_version(&configuration)
                .await
                .unwrap();
        }));
        // while the calls run, other copies change their credentials (a configuration is
        // immutable: the copies are new values, the calls keep the credentials they started with)
        if round % 2 == 0 {
            let cleared = with_token.without_credentials();
            assert!(!cleared.has_bearer_token());
            let renewed = with_token.with_bearer_token("tok-2").unwrap();
            assert!(renewed.has_bearer_token());
        }
        tokio::task::yield_now().await;
    }
    for call in calls {
        call.await.unwrap();
    }
    let sent = requests(&server).await;
    assert_eq!(sent.len(), 40);
    for request in &sent {
        assert_eq!(
            request
                .headers
                .get("authorization")
                .unwrap()
                .to_str()
                .unwrap(),
            "Bearer tok-1"
        );
    }
}

#[tokio::test]
async fn an_empty_required_query_string_is_refused_before_anything_is_sent() {
    use operaton_rest_client::apis::{
        authorization_api, historic_process_instance_api, identity_api,
    };
    let server = stub().await;
    answer(&server, 200, "application/json", "{}").await;
    let c = configuration(&server);
    refused(
        identity_api::get_group_info(&c, identity_api::GetGroupInfoParams::new(String::new()))
            .await
            .unwrap_err(),
        "userId",
    );
    refused(
        authorization_api::is_user_authorized(
            &c,
            authorization_api::IsUserAuthorizedParams::new(String::new(), "r".to_owned(), 0),
        )
        .await
        .unwrap_err(),
        "permissionName",
    );
    refused(
        authorization_api::is_user_authorized(
            &c,
            authorization_api::IsUserAuthorizedParams::new("READ".to_owned(), String::new(), 0),
        )
        .await
        .unwrap_err(),
        "resourceName",
    );
    refused(
        historic_process_instance_api::get_historic_process_instance_duration_report(
            &c,
            historic_process_instance_api::GetHistoricProcessInstanceDurationReportParams::new(
                String::new(),
                "month".to_owned(),
            ),
        )
        .await
        .unwrap_err(),
        "reportType",
    );
    refused(
        historic_process_instance_api::get_historic_process_instance_duration_report(
            &c,
            historic_process_instance_api::GetHistoricProcessInstanceDurationReportParams::new(
                "duration".to_owned(),
                String::new(),
            ),
        )
        .await
        .unwrap_err(),
        "periodUnit",
    );
    assert!(requests(&server).await.is_empty(), "a request went out");
    // a value that is there is sent, an integer 0 included
    let _ = authorization_api::is_user_authorized(
        &c,
        authorization_api::IsUserAuthorizedParams::new("READ".to_owned(), "r".to_owned(), 0),
    )
    .await;
    let sent = requests(&server).await;
    assert_eq!(
        sent[0].url.query(),
        Some("permissionName=READ&resourceName=r&resourceType=0")
    );
}

fn refused<T: std::fmt::Debug>(error: Error<T>, name: &str) {
    match error {
        Error::QueryParameter(e) => assert_eq!(e.name(), name),
        other => panic!("{name}: {other:?}"),
    }
}
