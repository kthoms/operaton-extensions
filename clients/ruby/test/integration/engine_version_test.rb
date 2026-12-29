# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
# frozen_string_literal: true

require_relative "integration_helper"

class EngineVersionTest < Minitest::Test
  def test_the_engine_under_test_is_the_declared_version
    engine = Engine.from_env
    assert_equal engine.version, engine.get("/version")["version"], "OPERATON_VERSION does not match the engine at OPERATON_URL"
  end
end
