# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
# frozen_string_literal: true

require "time"
require "timeout"
require_relative "integration_helper"

class ClientIntegrationTest < IntegrationTest
  # What the engine answers to a call on an external task id it does not know.
  EXPECTED_UNKNOWN_TASK_STATUS = 404

  def typed_start_variables
    {
      "s" => { "type" => "String", "value" => "héllo" },
      "i" => { "type" => "Integer", "value" => 42 },
      "sh" => { "type" => "Short", "value" => 7 },
      "l" => { "type" => "Long", "value" => 9_007_199_254_740_993 },
      "d" => { "type" => "Double", "value" => 1.25 },
      "b" => { "type" => "Boolean", "value" => true },
      "n" => { "type" => "Null", "value" => nil },
      "dt" => { "type" => "Date", "value" => "2030-01-23T13:42:42.000+0200" },
      "j" => { "type" => "Json", "value" => '{"items":[1,2,{"x":null}]}' },
      "x" => { "type" => "Xml", "value" => "<root a=\"1\"/>" },
      "by" => { "type" => "Bytes", "value" => "AP8Q" },
      "f" => { "type" => "File", "value" => "aGVsbG8gZmlsZQ==", "valueInfo" => { "filename" => "hello.txt", "mimeType" => "text/plain", "encoding" => "UTF-8" } }
    }
  end

  def test_fetch_and_lock_reads_every_variable_type_and_complete_writes_them
    pid = @engine.start(@key, variables: typed_start_variables, business_key: "order-1")
    seen = {}
    c = new_client(worker_id: "it-worker")
    c.subscribe(@topic, lock_duration: 60, include_extension_properties: true) do |task, service|
      v = task.variables
      seen[:task] = task
      seen[:values] = v.to_h.transform_values { |value| value.is_a?(OperatonFile) ? value.load.content : value }
      seen[:types] = v.typed_to_h.transform_values(&:type)
      seen[:file_mime_type] = v["f"].mime_type
      seen[:file_value_info] = v.typed("f").value_info
      service.complete(
        {
          out_string: "ünï", out_int: 1, out_long: 2**40, out_double: 2.5, out_bool: false, out_null: nil,
          out_date: Time.utc(2030, 1, 23, 11, 42, 42), out_json: { "a" => [1, nil] }, out_short: Typed.short(3),
          out_xml: Typed.xml("<a/>"), out_bytes: Typed.bytes("\x00\xFF".b),
          out_file: OperatonFile.from_content("content", filename: "out.txt", mime_type: "text/plain"),
          out_transient: Typed.string("never stored")
        },
        { local_note: "local" }
      )
    end
    c.start
    wait_for_stage(pid, "after")

    task = seen.fetch(:task)
    assert_equal "order-1", task.business_key
    assert_equal "it-worker", task.worker_id
    assert_equal @key, task.process_definition_key
    assert_equal pid, task.process_instance_id
    assert_nil task.retries
    assert_equal({ "stage" => "it" }, task.extension_properties)
    assert_predicate task.lock_expiration_time, :itself

    values = seen[:values]
    assert_equal "héllo", values["s"]
    assert_equal 42, values["i"]
    assert_equal 7, values["sh"]
    assert_equal 9_007_199_254_740_993, values["l"]
    assert_equal 1.25, values["d"]
    assert_equal true, values["b"]
    assert_nil values["n"]
    assert_equal Time.utc(2030, 1, 23, 11, 42, 42), values["dt"]
    assert_equal({ "items" => [1, 2, { "x" => nil }] }, values["j"])
    assert_equal "<root a=\"1\"/>", values["x"]
    assert_equal "\x00\xFF\x10".b, values["by"]
    assert_equal "hello file", values["f"]
    # the engine's key is valueInfo.mimeType: sent by the test, it must arrive as the file's MIME type
    assert_equal "text/plain", seen[:file_mime_type]
    assert_equal "text/plain", seen[:file_value_info]["mimeType"]
    assert_equal "hello.txt", seen[:file_value_info]["filename"]
    assert_equal %w[String Integer Short Long Double Boolean Null Date Json Xml Bytes File], seen[:types].values_at("s", "i", "sh", "l", "d", "b", "n", "dt", "j", "x", "by", "f")

    stored = @engine.variables(pid)
    assert_equal({ "type" => "String", "value" => "ünï" }, stored["out_string"].slice("type", "value"))
    assert_equal "Integer", stored["out_int"]["type"]
    assert_equal({ "type" => "Long", "value" => 2**40 }, stored["out_long"].slice("type", "value"))
    assert_equal({ "type" => "Double", "value" => 2.5 }, stored["out_double"].slice("type", "value"))
    assert_equal({ "type" => "Boolean", "value" => false }, stored["out_bool"].slice("type", "value"))
    assert_equal "Null", stored["out_null"]["type"]
    assert_equal "Date", stored["out_date"]["type"]
    assert_equal "2030-01-23T11:42:42.000+0000", stored["out_date"]["value"]
    assert_equal "Json", stored["out_json"]["type"]
    assert_equal({ "a" => [1, nil] }, JSON.parse(stored["out_json"]["value"]))
    assert_equal({ "type" => "Short", "value" => 3 }, stored["out_short"].slice("type", "value"))
    assert_equal({ "type" => "Xml", "value" => "<a/>" }, stored["out_xml"].slice("type", "value"))
    assert_equal "Bytes", stored["out_bytes"]["type"]
    assert_equal "\x00\xFF".b, @engine.get_bytes("/process-instance/#{pid}/variables/out_bytes/data")
    assert_equal "File", stored["out_file"]["type"]
    assert_equal "out.txt", stored["out_file"]["valueInfo"]["filename"]
    # the MIME type the client wrote is the one the engine stored (read back from the REST API, not the client)
    assert_equal "text/plain", stored["out_file"]["valueInfo"]["mimeType"]
    assert_equal "text/plain", stored["f"]["valueInfo"]["mimeType"], "the engine stores the MIME type of the start variable under mimeType"
    assert_equal "content", @engine.get_bytes("/process-instance/#{pid}/variables/out_file/data")
    refute stored.key?("local_note"), "a local variable must not become a process variable"
  end

  def test_object_variable_round_trip
    pid = @engine.start(@key)
    c = new_client
    c.subscribe(@topic) do |_task, service|
      service.complete({ list: Typed.object(%w[a b], "java.util.ArrayList") })
    end
    c.start
    wait_for_stage(pid, "after")
    stored = @engine.variables(pid)["list"]
    assert_equal "Object", stored["type"]
    assert_equal "java.util.ArrayList", stored["valueInfo"]["objectTypeName"]
    assert_equal %w[a b], JSON.parse(stored["value"])
  end

  def test_failing_handler_decrements_retries_and_ends_in_an_incident
    pid = @engine.start(@key)
    attempts = Queue.new
    c = new_client(max_attempts: 2, retry_timeout: 0.1)
    c.subscribe(@topic) do |_task, _service|
      attempts << true
      raise ArgumentError, "payment gateway said no"
    end
    c.start
    eventually(timeout: 60, message: "no incident") { @engine.incidents(pid).any? }
    assert_equal 2, attempts.size
    incident = @engine.incidents(pid).first
    assert_equal "failedExternalTask", incident["incidentType"]
    assert_equal "payment gateway said no", incident["incidentMessage"]
    task = @engine.external_task(pid)
    assert_equal 0, task["retries"]
    assert_equal "payment gateway said no", task["errorMessage"]
    details = @engine.get_bytes("/external-task/#{task['id']}/errorDetails").force_encoding("UTF-8")
    assert_match(/ArgumentError: payment gateway said no/, details)
  end

  def test_explicit_failure_with_retries_and_retry_timeout
    pid = @engine.start(@key)
    c = new_client
    c.subscribe(@topic) do |_task, service|
      service.handle_failure(error_message: "partner down", error_details: "details here", retries: 5, retry_timeout: 600)
    end
    c.start
    task = eventually(timeout: 60) do
      t = @engine.external_task(pid)
      t if t && t["retries"] == 5
    end
    assert_equal "partner down", task["errorMessage"]
    assert_operator Time.parse(task["lockExpirationTime"]) - Time.now, :>, 300, "not fetchable again before the retry timeout is over"
    assert_empty @engine.incidents(pid)
  end

  def test_bpmn_error_is_caught_by_the_boundary_event
    pid = @engine.start(@key)
    c = new_client
    c.subscribe(@topic) { |_task, _service| raise BpmnError.new("BIZ_ERROR", "not allowed", { reason: "limit" }) }
    c.start
    wait_for_stage(pid, "handled")
    assert_equal "limit", @engine.variables(pid)["reason"]["value"]
  end

  def test_bpmn_error_through_the_service_with_an_unknown_code_is_not_caught
    pid = @engine.start(@key)
    c = new_client
    c.subscribe(@topic) { |_task, service| service.handle_bpmn_error("OTHER") }
    c.start
    eventually(timeout: 60) { @engine.external_task(pid).nil? && @engine.active_task_keys(pid).empty? }
  end

  def test_extend_lock_moves_the_lock_expiration
    pid = @engine.start(@key)
    before = after = nil
    c = new_client
    c.subscribe(@topic, lock_duration: 20) do |task, service|
      before = Time.parse(@engine.external_task(pid)["lockExpirationTime"])
      service.extend_lock(600)
      after = Time.parse(@engine.external_task(pid)["lockExpirationTime"])
      service.complete
      task
    end
    c.start
    wait_for_stage(pid, "after")
    assert_operator after - before, :>, 300
  end

  def test_unlock_returns_the_task_to_the_pool
    pid = @engine.start(@key)
    first = Queue.new
    c = new_client(worker_id: "first")
    c.subscribe(@topic) do |_task, service|
      first << true
      service.unlock
    end
    c.start
    first.pop
    c.stop
    assert_nil @engine.external_task(pid)["workerId"]
    second = new_client(worker_id: "second")
    second.subscribe(@topic) { |_task, service| service.complete }
    second.start
    wait_for_stage(pid, "after")
  end

  def test_a_handler_that_forgets_to_end_the_task_leaves_it_unlocked
    pid = @engine.start(@key)
    seen = Queue.new
    c = new_client
    c.subscribe(@topic) { |_task, _service| seen << true }
    c.start
    seen.pop
    eventually(timeout: 60) { @engine.external_task(pid)["workerId"].nil? }
  end

  # Pops with a deadline and fails with a message: a failed run must never hang on a queue.
  def pop_within(queue, seconds, what)
    queue.pop(timeout: seconds) || flunk("timed out after #{seconds} s waiting for #{what}")
  end

  def test_an_expired_lock_lets_another_worker_fetch_the_task
    pid = @engine.start(@key)
    locked = Queue.new
    release = Queue.new
    stale_error = Queue.new
    first = new_client(worker_id: "first")
    subscription = first.subscribe(@topic, lock_duration: 2) do |task, service|
      subscription.unsubscribe # this worker must not fetch the task again itself
      locked << [task, now]
      # bounded, so a failed assertion in the test body cannot keep this handler thread (and stop) alive
      release.pop(timeout: 120) || raise("the test never released the first worker")
      begin
        service.complete
        stale_error << nil
      rescue EngineError => e
        stale_error << e
      end
    end
    begin
      first.start
      task, locked_at = pop_within(locked, 30, "the first worker to lock the task")
      assert_equal "first", task.worker_id

      second = new_client(worker_id: "second")
      refetched = Queue.new
      second.subscribe(@topic, lock_duration: 60) do |again, service|
        refetched << [again, now]
        service.complete
      end
      second.start
      again, refetched_at = pop_within(refetched, 60, "the second worker to fetch the task after the lock expired")
      assert_equal task.id, again.id
      assert_equal "second", again.worker_id
      assert_operator refetched_at - locked_at, :>=, 1.5, "the task was handed out before its 2 s lock could have expired"
      wait_for_stage(pid, "after")

      release << true # the first worker now completes a task it no longer holds
      error = pop_within(stale_error, 30, "the first worker's completion attempt to end")
      assert_kind_of EngineError, error, "the engine accepted a completion from a worker whose lock had expired"
    ensure
      release << true # never leave the first handler blocked: stop would wait for it
    end
  end

  def test_business_key_filter
    wanted = @engine.start(@key, business_key: "wanted")
    other = @engine.start(@key, business_key: "other")
    c = new_client
    c.subscribe(@topic, business_key: "wanted") { |_task, service| service.complete }
    c.start
    wait_for_stage(wanted, "after")
    c.stop # both instances existed before the first fetch: the client would have taken the other one as well
    assert_equal "work", @engine.external_task(other)["activityId"]
    assert_nil @engine.external_task(other)["workerId"]
  end

  def test_process_definition_key_and_variable_filters
    pid = @engine.start(@key, variables: { "region" => { "type" => "String", "value" => "eu" } })
    skipped = @engine.start(@key, variables: { "region" => { "type" => "String", "value" => "us" } })
    c = new_client
    c.subscribe(@topic, process_definition_key: @key, process_variables: { region: "eu" }, variables: %w[region]) do |task, service|
      service.complete(seen_region: task.variables["region"])
    end
    c.start
    wait_for_stage(pid, "after")
    c.stop
    assert_nil @engine.external_task(skipped)["workerId"]
    assert_equal "eu", @engine.variables(pid)["seen_region"]["value"]
  end

  def test_only_the_requested_variables_are_fetched
    pid = @engine.start(@key, variables: { "a" => { "type" => "String", "value" => "1" }, "b" => { "type" => "String", "value" => "2" } })
    names = nil
    c = new_client
    c.subscribe(@topic, variables: %w[a]) do |task, service|
      names = task.variables.names
      service.complete
    end
    c.start
    wait_for_stage(pid, "after")
    assert_equal %w[a], names
  end

  def test_set_variables_on_the_process_instance
    pid = @engine.start(@key)
    c = new_client
    c.subscribe(@topic) do |_task, service|
      service.set_variables({ early: "set before completing" })
      service.set_variables({ scoped: 5 }, local: true)
      service.complete
    end
    c.start
    wait_for_stage(pid, "after")
    assert_equal "set before completing", @engine.variables(pid)["early"]["value"]
  end

  def test_graceful_stop_lets_the_running_handler_finish
    pid = @engine.start(@key)
    started = Queue.new
    release = Queue.new
    c = new_client
    c.subscribe(@topic) do |_task, service|
      started << true
      release.pop
      service.complete
    end
    c.start
    started.pop
    stopper = Thread.new { c.stop }
    eventually { !c.running? }
    release << true
    stopper.join(60)
    refute_predicate stopper, :alive?
    wait_for_stage(pid, "after")
    assert_equal 0, c.active_tasks
  end

  # Signals when a fetch-and-lock request has started (an interceptor runs inside the request, after
  # the client marked itself as being in a request), so a test never waits a fixed time for it.
  def fetch_signal
    signal = Queue.new
    interceptor = ->(request) { signal << true if request.url.end_with?("/external-task/fetchAndLock") }
    [signal, interceptor]
  end

  def await_fetch(signal)
    eventually(timeout: 30, message: "the client never sent a fetch-and-lock request") { !signal.empty? }
  end

  def now = Process.clock_gettime(Process::CLOCK_MONOTONIC)

  def test_stop_cancels_the_long_poll_against_the_real_engine
    signal, interceptor = fetch_signal
    c = new_client(async_response_timeout: 20, interceptors: [interceptor])
    c.subscribe(@topic) { |_task, service| service.complete }
    c.start
    await_fetch(signal) # no task exists: the engine holds this request for the whole 20 s
    started = now
    c.stop
    elapsed = now - started
    # without the cancellation, stop would wait for the engine's answer, 20 s (async_response_timeout)
    assert_operator elapsed, :<, 5, "stop did not interrupt the long poll (took #{elapsed.round(1)} s of 20)"
    refute c.running?
  end

  def test_engine_errors_carry_status_and_type
    c = new_client
    error = assert_raises(EngineError) { c.task_service.complete("does-not-exist") }
    assert_equal EXPECTED_UNKNOWN_TASK_STATUS, error.status
    refute_nil error.type
    assert_match(/does-not-exist/, error.message)
  end

  def test_wrong_worker_cannot_complete_a_locked_task
    pid = @engine.start(@key)
    locked = Queue.new
    release = Queue.new
    c = new_client(worker_id: "owner")
    c.subscribe(@topic) do |task, service|
      locked << task
      release.pop
      service.complete
    end
    c.start
    task = locked.pop
    intruder = new_client(worker_id: "intruder")
    error = assert_raises(EngineError) { intruder.task_service.complete(task) }
    assert_equal 400, error.status
    release << true
    wait_for_stage(pid, "after")
  end

  def test_long_poll_wakes_up_when_a_task_is_created
    signal, interceptor = fetch_signal
    c = new_client(async_response_timeout: 20, interceptors: [interceptor])
    done = Queue.new
    c.subscribe(@topic) do |_task, service|
      service.complete
      done << true
    end
    c.start
    await_fetch(signal)
    started = now
    pid = @engine.start(@key)
    done.pop
    # whether the engine parked the request already or answers it with the task: the task is handled
    # long before the 20 s the long poll would otherwise have been held
    assert_operator now - started, :<, 10
    wait_for_stage(pid, "after")
  end

  def test_unreachable_engine_is_retried_with_growing_back_off
    lines = Queue.new
    logger = Object.new
    %i[debug info warn].each { |l| logger.define_singleton_method(l) { |_m| nil } }
    logger.define_singleton_method(:error) { |m| lines << [Process.clock_gettime(Process::CLOCK_MONOTONIC), m] }
    # delays: 0.1 * 2**n, at most 0.8 s: 0.2, 0.4, 0.8, 0.8
    c = Client.new(base_url: "http://127.0.0.1:1/engine-rest", logger: logger, interval: 0.1, backoff_factor: 2,
                   backoff_max_delay: 0.8, async_response_timeout: 0)
    @clients << c
    c.subscribe(@topic) { nil }
    c.start
    entries = Array.new(5) { Timeout.timeout(30) { lines.pop } }
    delays = entries.map { |_, m| Float(m[/next poll in ([0-9.]+) s/, 1] || flunk("no delay in: #{m}")) }
    assert_equal [0.2, 0.4, 0.8, 0.8, 0.8], delays, "the pause grows by the factor and stops at backoff_max_delay"
    entries.each_cons(2).zip(delays) do |((t1, _), (t2, _)), delay|
      assert_operator t2 - t1, :>=, delay * 0.9, "the next poll came before the announced pause of #{delay} s"
    end
    assert c.running?
  end
end
