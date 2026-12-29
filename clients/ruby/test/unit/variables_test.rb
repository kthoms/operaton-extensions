# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
# frozen_string_literal: true

require "test_helper"

class VariablesTest < Minitest::Test
  include TestSupport

  def wire_of(value) = Variables.from("v" => value).dirty_wire["v"]

  # [ruby value, wire type, wire value] for every type inferred from a plain Ruby value
  INFERENCE = [
    [nil, "Null", nil],
    [true, "Boolean", true],
    [false, "Boolean", false],
    ["text", "String", "text"],
    [42, "Integer", 42],
    [-(2**31), "Integer", -(2**31)],
    [2**31, "Long", 2**31],
    [(2**63) - 1, "Long", (2**63) - 1],
    [1.5, "Double", 1.5],
    [{ "a" => [1, 2] }, "Json", '{"a":[1,2]}'],
    [[1, "x", nil], "Json", '[1,"x",null]'],
    [Time.utc(2030, 1, 23, 13, 42, 42, 123_456), "Date", "2030-01-23T13:42:42.123+0000"],
    [Time.new(2030, 1, 23, 15, 42, 42, "+02:00"), "Date", "2030-01-23T13:42:42.000+0000"]
  ].freeze

  def test_inference_of_every_plain_value
    INFERENCE.each do |value, type, wire|
      actual = wire_of(value)
      assert_equal type, actual["type"], "type of #{value.inspect}"
      if wire.nil?
        assert_nil actual["value"]
      else
        assert_equal wire, actual["value"], "wire value of #{value.inspect}"
      end
    end
  end

  def test_integer_boundaries
    assert_equal "Integer", wire_of((2**31) - 1)["type"]
    assert_equal "Long", wire_of(-(2**31) - 1)["type"]
    error = assert_raises(VariableError) { wire_of(2**63) }
    assert_match(/64 bits/, error.message)
    assert_raises(VariableError) { wire_of(-(2**63) - 1) }
  end

  def test_explicit_types
    assert_equal({ "type" => "Short", "value" => 7, "valueInfo" => {} }, wire_of(Typed.short(7)))
    assert_equal({ "type" => "Long", "value" => 7, "valueInfo" => {} }, wire_of(Typed.long(7)))
    assert_equal({ "type" => "Double", "value" => 3.0, "valueInfo" => {} }, wire_of(Typed.double(3)))
    assert_equal({ "type" => "Xml", "value" => "<a/>", "valueInfo" => {} }, wire_of(Typed.xml("<a/>")))
    assert_equal({ "type" => "Json", "value" => '{"k":1}', "valueInfo" => {} }, wire_of(Typed.json('{"k":1}')))
    assert_equal({ "type" => "Json", "value" => '"text"', "valueInfo" => {} }, wire_of(Typed.json("text".to_json)))
    assert_equal({ "type" => "Null", "value" => nil, "valueInfo" => {} }, wire_of(Typed.null))
  end

  def test_bytes_are_base64
    wire = wire_of(Typed.bytes("\x00\xFF\x10".b))
    assert_equal "Bytes", wire["type"]
    assert_equal "AP8Q", wire["value"]
  end

  def test_file_carries_name_mime_type_and_encoding
    file = OperatonFile.from_content("hello", filename: "a.txt", mime_type: "text/plain", encoding: "UTF-8")
    wire = wire_of(file)
    assert_equal "File", wire["type"]
    assert_equal "aGVsbG8=", wire["value"]
    assert_equal({ "filename" => "a.txt", "mimetype" => "text/plain", "encoding" => "UTF-8" }, wire["valueInfo"])
  end

  def test_object_variable
    wire = wire_of(Typed.object({ "n" => 1 }, "com.acme.Order"))
    assert_equal "Object", wire["type"]
    assert_equal '{"n":1}', wire["value"]
    assert_equal({ "objectTypeName" => "com.acme.Order", "serializationDataFormat" => "application/json" }, wire["valueInfo"])
    xml = wire_of(Typed.object("<o/>", "com.acme.Order", "application/xml"))
    assert_equal "<o/>", xml["value"]
    assert_raises(VariableError) { wire_of(Typed.object({ "n" => 1 }, "com.acme.Order", "application/xml")) }
    assert_raises(VariableError) { wire_of(Typed.object("{}", "")) }
  end

  def test_transient
    variables = Variables.new
    variables.set_transient("t", "x")
    assert_equal true, variables.dirty_wire["t"]["valueInfo"]["transient"]
  end

  def test_invalid_values_fail_loudly
    assert_raises(VariableError) { wire_of(Float::NAN) }
    assert_raises(VariableError) { wire_of(Float::INFINITY) }
    assert_raises(VariableError) { wire_of(:symbol) }
    assert_raises(VariableError) { wire_of(Object.new) }
    assert_raises(VariableError) { wire_of(Date.new(2030, 1, 1)) } if defined?(Date)
    assert_raises(VariableError) { wire_of(Typed.short(2**15)) }
    assert_raises(VariableError) { wire_of(Typed.integer(2**31)) }
    assert_raises(VariableError) { wire_of(Typed.boolean("true")) }
    assert_raises(VariableError) { wire_of(Typed.double(Float::NAN)) }
    assert_raises(VariableError) { wire_of(Typed.date("2030-01-01")) }
    assert_raises(VariableError) { wire_of(Typed.bytes(5)) }
    assert_raises(VariableError) { wire_of(Typed.file("x")) }
    assert_raises(VariableError) { wire_of(TypedValue.new("Unknown", 1)) }
    assert_raises(VariableError) { wire_of({ "a" => Float::NAN }) }
  end

  def test_binary_string_that_is_not_text_is_refused
    error = assert_raises(VariableError) { wire_of("\xFF\xFE".b) }
    assert_match(/Typed\.bytes/, error.message)
    assert_equal "é", wire_of("é".b)["value"].force_encoding("UTF-8")
    assert_equal "é", wire_of("é".encode("ISO-8859-1"))["value"]
  end

  def test_names_are_strings_and_not_empty
    assert_equal %w[a], Variables.from(a: 1).names
    assert_raises(VariableError) { Variables.new.set("", 1) }
  end

  def test_only_what_changed_is_dirty
    variables = Variables.new({ "old" => { "type" => "String", "value" => "x" } })
    assert_empty variables.dirty_wire
    variables["new"] = 1
    assert_equal %w[new], variables.dirty_wire.keys
    assert_equal %w[old new], variables.names
  end

  def test_fetched_variables_are_read_only
    variables = Variables.new({}, read_only: true)
    error = assert_raises(VariableError) { variables.set("a", 1) }
    assert_match(/read-only/, error.message)
    assert_raises(VariableError) { variables.set_transient("a", 1) }
  end

  def test_to_wire_accepts_nil_hash_and_variables
    assert_nil Variables.to_wire(nil)
    assert_equal %w[a], Variables.to_wire({ "a" => 1 }).keys
    assert_equal %w[b], Variables.to_wire(Variables.from(b: 2)).keys
    assert_raises(VariableError) { Variables.to_wire("not a hash") }
  end

  def fetched(wire) = Variables.new(wire, read_only: true)

  def test_reading_every_type
    variables = fetched(
      "s" => { "type" => "String", "value" => "x" },
      "b" => { "type" => "Boolean", "value" => true },
      "i" => { "type" => "Integer", "value" => 5 },
      "sh" => { "type" => "Short", "value" => 5 },
      "l" => { "type" => "Long", "value" => 9_007_199_254_740_993 },
      "ls" => { "type" => "Long", "value" => "9223372036854775807" },
      "d" => { "type" => "Double", "value" => 2 },
      "n" => { "type" => "Null", "value" => nil },
      "j" => { "type" => "Json", "value" => '{"a":[1,{"b":null}]}' },
      "x" => { "type" => "Xml", "value" => "<a/>" },
      "by" => { "type" => "Bytes", "value" => "AP8Q" },
      "oj" => { "type" => "Object", "value" => '{"n":1}', "valueInfo" => { "objectTypeName" => "T", "serializationDataFormat" => "application/json" } },
      "ox" => { "type" => "Object", "value" => "<o/>", "valueInfo" => { "objectTypeName" => "T", "serializationDataFormat" => "application/xml" } },
      "u" => { "type" => "Weird", "value" => { "k" => 1 } }
    )
    assert_equal "x", variables["s"]
    assert_equal true, variables["b"]
    assert_equal 5, variables["i"]
    assert_equal 5, variables["sh"]
    assert_equal 9_007_199_254_740_993, variables["l"]
    assert_equal 9_223_372_036_854_775_807, variables["ls"]
    assert_equal 2.0, variables["d"]
    assert_instance_of Float, variables["d"]
    assert_nil variables["n"]
    assert variables.key?("n")
    assert_equal({ "a" => [1, { "b" => nil }] }, variables["j"])
    assert_equal "<a/>", variables["x"]
    assert_equal "\x00\xFF\x10".b, variables["by"]
    assert_equal Encoding::BINARY, variables["by"].encoding
    assert_equal({ "n" => 1 }, variables["oj"])
    assert_equal "<o/>", variables["ox"]
    assert_equal({ "k" => 1 }, variables["u"])
    assert_equal "Weird", variables.typed("u").type
    assert_equal "Long", variables.typed("ls").type
    assert_nil variables["missing"]
    refute variables.key?("missing")
    assert_equal "T", variables.typed("oj").value_info["objectTypeName"]
    assert_equal variables.names.sort, variables.to_h.keys.sort
    assert_equal "String", variables.typed_to_h["s"].type
  end

  def test_reading_dates
    variables = fetched(
      "a" => { "type" => "Date", "value" => "2030-01-23T13:42:42.123+0200" },
      "b" => { "type" => "Date", "value" => "2030-01-23T13:42:42.000Z" },
      "c" => { "type" => "Date", "value" => "2030-01-23T13:42:42+05:30" },
      "d" => { "type" => "Date", "value" => "2030-01-23T13:42:42.123456789-0800" },
      "e" => { "type" => "Date", "value" => nil }
    )
    assert_equal Time.utc(2030, 1, 23, 11, 42, 42, 123_000), variables["a"]
    assert_equal 7200, variables["a"].utc_offset
    assert_equal Time.utc(2030, 1, 23, 13, 42, 42), variables["b"]
    assert_equal 19_800, variables["c"].utc_offset
    assert_equal(-28_800, variables["d"].utc_offset)
    assert_equal Rational(123_456_789, 1_000_000_000), variables["d"].subsec
    assert_nil variables["e"]
  end

  def test_malformed_wire_values_fail_loudly
    assert_raises(VariableError) { fetched("a" => { "type" => "Date", "value" => "yesterday" })["a"] }
    assert_raises(VariableError) { fetched("a" => { "type" => "Date", "value" => "2030-13-45T25:00:00.000+0000" })["a"] }
    assert_raises(VariableError) { fetched("a" => { "type" => "Json", "value" => "{" })["a"] }
    assert_raises(VariableError) { fetched("a" => { "type" => "Long", "value" => "abc" })["a"] }
    assert_raises(VariableError) { fetched("a" => { "type" => "Integer", "value" => true })["a"] }
    assert_raises(VariableError) { fetched("a" => { "type" => "Double", "value" => "abc" })["a"] }
  end

  def test_a_string_that_looks_like_a_date_or_number_stays_a_string
    variables = fetched("a" => { "type" => "String", "value" => "2030-01-23T13:42:42.000+0000" }, "b" => { "type" => "String", "value" => "42" })
    assert_equal "2030-01-23T13:42:42.000+0000", variables["a"]
    assert_equal "42", variables["b"]
  end

  def test_json_scalars_and_big_numbers_keep_their_value
    variables = fetched("a" => { "type" => "Json", "value" => "9223372036854775807" }, "b" => { "type" => "Json", "value" => '"s"' })
    assert_equal 9_223_372_036_854_775_807, variables["a"]
    assert_equal "s", variables["b"]
  end

  def test_inline_file_value
    variables = fetched("f" => { "type" => "File", "value" => "aGVsbG8=", "valueInfo" => { "filename" => "a.txt", "mimetype" => "text/plain" } })
    file = variables["f"]
    assert_predicate file, :loaded?
    assert_equal "hello", file.content
    assert_equal "a.txt", file.filename
    assert_equal "text/plain", file.mime_type
  end

  def test_remote_file_value_is_loaded_on_demand
    calls = []
    variables = Variables.new({ "f" => { "type" => "File", "value" => nil, "valueInfo" => { "filename" => "r.bin" } } },
                              read_only: true, file_loader: lambda { |name|
                                calls << name
                                "bytes".b
                              })
    file = variables["f"]
    refute_predicate file, :loaded?
    error = assert_raises(ClientError) { file.content }
    assert_match(/load/, error.message)
    assert_empty calls
    assert_same file, file.load
    assert_equal "bytes", file.content
    assert_equal %w[f], calls
  end

  def test_remote_file_without_a_loader_fails_loudly
    file = Variables.new({ "f" => { "type" => "File", "value" => nil } }, read_only: true)["f"]
    assert_equal "f", file.filename
    assert_raises(ClientError) { file.load }
  end

  def test_file_from_path_and_validation
    path = File.join(Dir.tmpdir, "operaton-ruby-test-#{Process.pid}.txt")
    File.binwrite(path, "abc")
    file = OperatonFile.from_path(path)
    assert_equal File.basename(path), file.filename
    assert_equal "abc", file.content
    assert_raises(Errno::ENOENT) { OperatonFile.from_path("#{path}.missing") }
  ensure
    FileUtils.rm_f(path) if path
  end

  def test_file_requires_filename_and_string_content
    assert_raises(ClientError) { OperatonFile.from_content("x", filename: "") }
    assert_raises(ClientError) { OperatonFile.from_content(5, filename: "a") }
    assert_match(/not loaded/, OperatonFile.remote("n") { "x" }.inspect)
  end
end
