# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
# frozen_string_literal: true

require_relative "external_task_client/version"
require_relative "external_task_client/errors"
require_relative "external_task_client/logger"
require_relative "external_task_client/auth"
require_relative "external_task_client/file"
require_relative "external_task_client/variables"
require_relative "external_task_client/engine_service"
require_relative "external_task_client/task"
require_relative "external_task_client/client"

module Operaton
  # An external task client for the Operaton process engine. See {Client}.
  module ExternalTaskClient
  end
end
