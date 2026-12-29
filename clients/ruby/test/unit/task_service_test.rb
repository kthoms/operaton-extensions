# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
# frozen_string_literal: true

require "test_helper"
require "support/fake_engine"

class TaskServiceTest < Minitest::Test
  include TestSupport

  def setup
    @engine = FakeEngine.new
    @engine.on(/POST .*/) { [204, nil] }
    @service = TaskService.new(EngineService.new(base_url: @engine.url, worker_id: "w", interceptors: [], request_timeout: 5))
    @task = ExternalTask.from_wire(wire_task, Variables.new)
  end

  def teardown
    @engine.stop
  end

  def last = @engine.requests.last

  def test_complete_with_hash_and_variables
    @service.complete(@task, { amount: 5, ok: true }, Variables.from("l" => "x"))
    assert_equal "/engine-rest/external-task/task-1/complete", last.path
    assert_equal({ "type" => "Integer", "value" => 5, "valueInfo" => {} }, last.json["variables"]["amount"])
    assert_equal %w[l], last.json["localVariables"].keys
  end

  def test_complete_accepts_a_task_id
    @service.complete("abc")
    assert_equal "/engine-rest/external-task/abc/complete", last.path
    refute last.json.key?("variables")
  end

  def test_a_missing_task_is_refused
    [nil, "", Object.new].each { |bad| assert_raises(ClientError, bad.inspect) { @service.unlock(bad) } }
    assert_empty @engine.requests
  end

  def test_handle_failure_converts_seconds_to_milliseconds
    @service.handle_failure(@task, error_message: "m", error_details: "d", retries: 2, retry_timeout: 1.5)
    assert_equal({ "errorMessage" => "m", "errorDetails" => "d", "retries" => 2, "retryTimeout" => 1500, "workerId" => "w" }, last.json)
  end

  def test_handle_failure_defaults_to_no_retries
    @service.handle_failure(@task, error_message: "m")
    assert_equal 0, last.json["retries"]
    assert_equal 0, last.json["retryTimeout"]
    refute last.json.key?("errorDetails")
  end

  def test_handle_failure_validation
    assert_raises(ClientError) { @service.handle_failure(@task, error_message: "") }
    assert_raises(ClientError) { @service.handle_failure(@task, error_message: nil) }
    assert_raises(ClientError) { @service.handle_failure(@task, error_message: "m", retries: -1) }
    assert_raises(ClientError) { @service.handle_failure(@task, error_message: "m", retries: 1.5) }
    assert_raises(ClientError) { @service.handle_failure(@task, error_message: "m", retry_timeout: -1) }
    assert_empty @engine.requests
  end

  def test_handle_bpmn_error
    @service.handle_bpmn_error(@task, "NOPE", "why", { reason: "x" })
    assert_equal "/engine-rest/external-task/task-1/bpmnError", last.path
    assert_equal "NOPE", last.json["errorCode"]
    assert_equal "why", last.json["errorMessage"]
    assert_equal "String", last.json["variables"]["reason"]["type"]
    assert_raises(ClientError) { @service.handle_bpmn_error(@task, "") }
  end

  def test_extend_lock_rounds_up_to_milliseconds
    @service.extend_lock(@task, 30)
    assert_equal 30_000, last.json["newDuration"]
    @service.extend_lock(@task, 0.0005)
    assert_equal 1, last.json["newDuration"]
    [0, -1, nil, "5", Float::NAN, Float::INFINITY].each { |bad| assert_raises(ClientError, bad.inspect) { @service.extend_lock(@task, bad) } }
  end

  def test_set_variables_process_and_local
    @service.set_variables(@task, { v: 1 })
    assert_equal "/engine-rest/process-instance/pi-1/variables", last.path
    @service.set_variables(@task, { v: 1 }, local: true)
    assert_equal "/engine-rest/execution/exec-1/localVariables", last.path
    assert_raises(ClientError) { @service.set_variables("just-an-id", { v: 1 }) }
  end

  def test_bound_service_marks_the_task_as_ended_only_by_ending_calls
    ended = 0
    bound = @service.bind(@task) { ended += 1 }
    bound.extend_lock(10)
    bound.set_variables({ a: 1 })
    assert_equal 0, ended
    bound.complete({ a: 1 })
    bound.handle_failure(error_message: "m")
    bound.handle_bpmn_error("E")
    bound.unlock
    assert_equal 4, ended
  end

  def test_bound_service_does_not_mark_a_failed_call_as_ended
    @engine.on(/POST .*complete/) { [500, { "message" => "x" }] }
    ended = false
    assert_raises(EngineError) { @service.bind(@task) { ended = true }.complete }
    refute ended
  end

  def test_the_task_exposes_its_fields
    task = ExternalTask.from_wire(wire_task("retries" => 2, "extensionProperties" => { "k" => "v" }, "unknownField" => 1), Variables.new)
    assert_equal "topic-a", task.topic_name
    assert_equal 2, task.retries
    assert_equal({ "k" => "v" }, task.extension_properties)
    assert_equal "bk", task.business_key
    refute task.info.key?(:variables)
  end
end
