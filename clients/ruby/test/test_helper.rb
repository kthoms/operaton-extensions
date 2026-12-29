# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
# frozen_string_literal: true

$LOAD_PATH.unshift(File.expand_path("../lib", __dir__))
require "date"
require "fileutils"
require "tmpdir"
require "minitest/autorun"
require "operaton/external_task_client"

module TestSupport
  include Operaton::ExternalTaskClient

  # Polls +block+ until it returns a truthy value or +timeout+ seconds passed (no fixed sleeps).
  def eventually(timeout: 10, message: "condition not met in time")
    deadline = Process.clock_gettime(Process::CLOCK_MONOTONIC) + timeout
    loop do
      result = yield
      return result if result

      flunk(message) if Process.clock_gettime(Process::CLOCK_MONOTONIC) > deadline

      sleep 0.005
    end
  end
end
