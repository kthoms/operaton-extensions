# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
# frozen_string_literal: true

require "test_helper"

class AuthTest < Minitest::Test
  include TestSupport

  def request = Request.new("GET", "http://x/y", {}, nil)

  def test_basic_sends_base64_credentials
    req = request
    Auth.basic("demo", "demo").call(req)
    assert_equal "Basic ZGVtbzpkZW1v", req.headers["Authorization"]
  end

  def test_basic_handles_non_ascii_credentials
    req = request
    Auth.basic("jürgen", "pä:ss").call(req)
    assert_equal "Basic #{['jürgen:pä:ss'.b].pack('m0')}", req.headers["Authorization"]
  end

  def test_incomplete_basic_credentials_are_refused
    assert_raises(ClientError) { Auth.basic("", "x") }
    assert_raises(ClientError) { Auth.basic(nil, "x") }
    assert_raises(ClientError) { Auth.basic("user", nil) }
    assert_raises(ClientError) { Auth.basic("user", "") }
    assert_raises(ClientError) { Auth.basic("a:b", "x") }
  end

  def test_bearer_token
    req = request
    Auth.bearer("tok").call(req)
    assert_equal "Bearer tok", req.headers["Authorization"]
  end

  def test_bearer_token_from_a_block_is_read_for_every_request
    tokens = %w[one two]
    auth = Auth.bearer { tokens.shift }
    first = request
    second = request
    auth.call(first)
    auth.call(second)
    assert_equal "Bearer one", first.headers["Authorization"]
    assert_equal "Bearer two", second.headers["Authorization"]
    assert_raises(ClientError) { auth.call(request) } # the block returns nil now
  end

  def test_empty_or_unsafe_tokens_are_refused_without_repeating_them
    assert_raises(ClientError) { Auth.bearer("") }
    assert_raises(ClientError) { Auth.bearer }
    error = assert_raises(ClientError) { Auth.bearer("abc\r\nX-Evil: 1") }
    refute_includes error.message, "abc"
    assert_raises(ClientError) { Auth.bearer { "bad\ntoken" }.call(request) }
  end

  def test_credentials_are_not_visible
    refute_match(/demo|tok/, Auth.basic("demo", "demo").inspect)
    refute_match(/secret-token/, Auth.bearer("secret-token").inspect)
    refute_match(/secret-token/, Auth.bearer("secret-token").to_s)
  end
end
