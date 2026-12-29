# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
# frozen_string_literal: true

require "test_helper"
require_relative "../../example/worker"

# The authentication the example worker reads from its environment.
class ExampleAuthTest < Minitest::Test
  include TestSupport

  def test_no_credentials_means_no_authentication
    assert_nil TicketTriage.auth_from_env({})
  end

  def test_user_and_password_give_basic_authentication
    req = Request.new("GET", "http://x/y", {}, nil)
    TicketTriage.auth_from_env("OPERATON_USER" => "demo", "OPERATON_PASSWORD" => "demo").call(req)
    assert_equal "Basic ZGVtbzpkZW1v", req.headers["Authorization"]
  end

  def test_a_token_gives_bearer_authentication
    req = Request.new("GET", "http://x/y", {}, nil)
    TicketTriage.auth_from_env("OPERATON_TOKEN" => "tok").call(req)
    assert_equal "Bearer tok", req.headers["Authorization"]
  end

  def test_a_user_without_a_password_fails_at_start
    error = assert_raises(ClientError) { TicketTriage.auth_from_env("OPERATON_USER" => "demo") }
    assert_match(/OPERATON_PASSWORD/, error.message)
    assert_raises(ClientError) { TicketTriage.auth_from_env("OPERATON_USER" => "demo", "OPERATON_PASSWORD" => "") }
  end

  def test_user_and_token_together_are_refused
    assert_raises(ClientError) { TicketTriage.auth_from_env("OPERATON_USER" => "demo", "OPERATON_PASSWORD" => "x", "OPERATON_TOKEN" => "t") }
  end
end
