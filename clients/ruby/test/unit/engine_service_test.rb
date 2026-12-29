# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
# frozen_string_literal: true

require "test_helper"
require "support/fake_engine"
require "socket"

class EngineServiceTest < Minitest::Test
  include TestSupport

  def setup
    @engine = FakeEngine.new
  end

  def teardown
    @engine.stop
  end

  def service(url: @engine.url, interceptors: [], timeout: 5)
    EngineService.new(base_url: url, worker_id: "w1", interceptors: interceptors, request_timeout: timeout)
  end

  def test_base_url_validation
    ["", nil, "   ", "ftp://x/y", "localhost:8080", "http://", "http://user:pw@host/x", "http://host/x?a=1", "http://host/x#f", "not a url"].each do |bad|
      assert_raises(ClientError, "base_url #{bad.inspect}") { service(url: bad) }
    end
    assert_equal "http://h:1/engine-rest", EngineService.normalize_base_url("http://h:1/engine-rest///")
  end

  def test_userinfo_password_is_not_echoed
    error = assert_raises(ClientError) { service(url: "http://user:topsecret@host/x") }
    refute_includes error.message, "topsecret"
  end

  def test_complete_sends_worker_id_and_variables
    @engine.on("POST /engine-rest/external-task/t1/complete") { [204, nil] }
    service.complete("t1", { "a" => { "type" => "String", "value" => "x", "valueInfo" => {} } }, nil)
    sent = @engine.requests.last
    assert_equal "application/json", sent.headers["content-type"]
    assert_equal "w1", sent.json["workerId"]
    assert_equal %w[a], sent.json["variables"].keys
    refute sent.json.key?("localVariables")
  end

  def test_failure_bpmn_error_extend_lock_and_unlock_bodies
    @engine.on(%r{POST /engine-rest/external-task/.*}) { [204, nil] }
    s = service
    s.handle_failure("t1", { "errorMessage" => "m", "retries" => 2, "retryTimeout" => 5000 })
    assert_equal({ "errorMessage" => "m", "retries" => 2, "retryTimeout" => 5000, "workerId" => "w1" }, @engine.requests.last.json)
    s.handle_bpmn_error("t1", "E", nil, nil)
    assert_equal({ "workerId" => "w1", "errorCode" => "E" }, @engine.requests.last.json)
    s.extend_lock("t1", 1500)
    assert_equal({ "workerId" => "w1", "newDuration" => 1500 }, @engine.requests.last.json)
    s.unlock("t1")
    assert_equal "/engine-rest/external-task/t1/unlock", @engine.requests.last.path
  end

  def test_set_variables_targets
    @engine.on(/POST .*/) { [204, nil] }
    service.set_variables({ "a" => {} }, process_instance_id: "pi 1")
    assert_equal "/engine-rest/process-instance/pi%201/variables", @engine.requests.last.path
    service.set_variables({ "a" => {} }, execution_id: "e1")
    assert_equal "/engine-rest/execution/e1/localVariables", @engine.requests.last.path
  end

  def test_path_segments_are_encoded_and_dangerous_ones_refused_before_sending
    @engine.on(/POST .*/) { [204, nil] }
    service.unlock("a/b?c#d%e é")
    assert_equal "/engine-rest/external-task/a%2Fb%3Fc%23d%25e%20%C3%A9/unlock", @engine.requests.last.path
    before = @engine.requests.size
    ["", ".", ".."].each { |bad| assert_raises(ClientError, bad.inspect) { service.unlock(bad) } }
    assert_equal before, @engine.requests.size
  end

  def test_engine_error_carries_status_type_code_and_message
    @engine.on("POST /engine-rest/external-task/t1/unlock") { [404, { "type" => "InvalidRequestException", "message" => "gone", "code" => 33 }] }
    error = assert_raises(EngineError) { service.unlock("t1") }
    assert_equal 404, error.status
    assert_equal "InvalidRequestException", error.type
    assert_equal 33, error.code
    assert_match(/gone/, error.message)
    assert_match(%r{POST http://127.0.0.1:\d+/engine-rest/external-task/t1/unlock}, error.request)
  end

  def test_engine_error_with_a_non_json_body_keeps_the_text
    @engine.on("POST /engine-rest/external-task/t1/unlock") { [502, "<html>bad gateway</html>"] }
    error = assert_raises(EngineError) { service.unlock("t1") }
    assert_equal 502, error.status
    assert_nil error.type
    assert_includes error.message, "bad gateway"
  end

  def test_a_long_error_body_is_truncated_in_the_message
    @engine.on("POST /engine-rest/external-task/t1/unlock") { [502, "x" * 50_000] }
    error = assert_raises(EngineError) { service.unlock("t1") }
    assert_operator error.message.length, :<, 2300
    assert_includes error.message, "(truncated, 50000 characters)"
    @engine.on("POST /engine-rest/external-task/t2/unlock") { [500, { "type" => "X", "message" => "y" * 5000 }] }
    json_error = assert_raises(EngineError) { service.unlock("t2") }
    assert_includes json_error.message, "(truncated"
  end

  def test_a_redirect_is_an_error_and_is_not_followed
    @engine.on("POST /engine-rest/external-task/t1/unlock") { [302, nil, { "Location" => "http://127.0.0.1:1/elsewhere" }] }
    error = assert_raises(EngineError) { service.unlock("t1") }
    assert_equal 302, error.status
    assert_equal 1, @engine.requests.size
  end

  def test_an_unreadable_2xx_answer_is_an_error
    @engine.on("POST /engine-rest/external-task/fetchAndLock") { [200, "<html>login</html>"] }
    error = assert_raises(ClientError) { service.fetch_and_lock({ "topics" => [] }, 0) }
    assert_match(/not JSON/, error.message)
    @engine.on("POST /engine-rest/external-task/fetchAndLock") { [200, { "not" => "an array" }] }
    assert_raises(ClientError) { service.fetch_and_lock({ "topics" => [] }, 0) }
  end

  def test_timeout_is_a_client_error
    @engine.on("POST /engine-rest/external-task/t1/unlock") do
      sleep 1
      [204, nil]
    end
    error = assert_raises(ClientError) { service(timeout: 0.2).unlock("t1") }
    assert_match(/timed out/, error.message)
  end

  def test_connection_failure_is_a_client_error
    port = TCPServer.open("127.0.0.1", 0) { |server| server.addr[1] }
    error = assert_raises(ClientError) { service(url: "http://127.0.0.1:#{port}/engine-rest").unlock("t1") }
    assert_match(/failed/, error.message)
  end

  def test_long_poll_gets_the_async_timeout_on_top_of_the_request_timeout
    @engine.on("POST /engine-rest/external-task/fetchAndLock") do
      sleep 0.5
      [200, []]
    end
    assert_equal [], service(timeout: 0.2).fetch_and_lock({ "topics" => [] }, 2000)
    assert_raises(ClientError) { service(timeout: 0.2).fetch_and_lock({ "topics" => [] }, 0) }
  end

  def test_interceptors_run_in_order_and_may_change_the_request
    @engine.on(/GET .*/) { [200, "x"] }
    seen = []
    first = lambda { |req|
      seen << :first
      req.headers["X-One"] = "1"
    }
    second = lambda { |req|
      seen << :second
      req.headers["X-Two"] = req.headers["X-One"]
    }
    service(interceptors: [first, second]).request_bytes("GET", "/anything")
    assert_equal %i[first second], seen
    assert_equal "1", @engine.requests.last.headers["x-two"]
  end

  def test_a_failing_interceptor_is_reported_and_nothing_is_sent
    broken = ->(_req) { raise "boom" }
    error = assert_raises(ClientError) { service(interceptors: [broken]).unlock("t1") }
    assert_match(/interceptor failed.*boom/, error.message)
    assert_empty @engine.requests
  end

  def test_secrets_do_not_appear_in_errors
    @engine.on(/POST .*/) { [500, { "type" => "X", "message" => "server broke" }] }
    error = assert_raises(EngineError) { service(interceptors: [Auth.basic("demo", "hunter2")]).unlock("t1") }
    refute_includes error.message, "hunter2"
    refute_includes error.message, "ZGVtbzpodW50ZXIy"
  end

  def test_file_content_falls_back_to_the_execution_variable_on_404
    @engine.on("GET /engine-rest/process-instance/pi/variables/f/data") { [404, { "type" => "X", "message" => "no" }] }
    @engine.on("GET /engine-rest/execution/ex/localVariables/f/data") { [200, "\x00\x01".b] }
    assert_equal "\x00\x01".b, service.file_content("pi", "ex", "f")
  end

  def test_file_content_does_not_hide_other_errors
    @engine.on("GET /engine-rest/process-instance/pi/variables/f/data") { [500, { "message" => "x" }] }
    assert_raises(EngineError) { service.file_content("pi", "ex", "f") }
    assert_equal 1, @engine.requests.size
  end
end
