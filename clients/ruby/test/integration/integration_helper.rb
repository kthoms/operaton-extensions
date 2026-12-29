# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
# frozen_string_literal: true

require "test_helper"
require "support/engine"

# Base class of the integration tests: a real engine (OPERATON_URL, OPERATON_VERSION), a fresh
# process per test, and a client that is always stopped afterwards.
class IntegrationTest < Minitest::Test
  include TestSupport

  def setup
    @engine = Engine.from_env
    @key, @topic = @engine.deploy_process(name.sub(/\Atest_/, "")[0, 20].tr("_", "-"))
    @clients = []
  end

  def teardown
    @clients.each { |c| c.stop(timeout: 30) }
    @engine.cleanup
  end

  def new_client(**)
    c = Client.new(base_url: @engine.url, logger: NullLogger.new, interval: 0.05, async_response_timeout: 2, **)
    @clients << c
    c
  end

  def wait_for_stage(process_instance_id, task_key, timeout: 60)
    eventually(timeout: timeout, message: "process #{process_instance_id} never reached #{task_key}") do
      @engine.active_task_keys(process_instance_id).include?(task_key)
    end
  end
end
