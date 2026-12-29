# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
# frozen_string_literal: true

require "json"
require "net/http"
require "securerandom"
require "time"
require "uri"

# A plain REST helper for the integration tests, independent of the client under test: deploys
# processes, starts instances and reads the outcome from the engine.
class Engine
  FIXTURE = File.expand_path("../fixtures/ruby-client-it.bpmn", __dir__)

  attr_reader :url, :version

  def self.from_env
    url = ENV.fetch("OPERATON_URL") { raise "OPERATON_URL is not set (the base URL of a running engine, e.g. http://localhost:8080/engine-rest)" }
    version = ENV.fetch("OPERATON_VERSION") { raise "OPERATON_VERSION is not set (the engine image tag, e.g. 2.2.3)" }
    new(url, version)
  end

  def initialize(url, version)
    @url = url.sub(%r{/+\z}, "")
    @version = version
  end

  def get(path) = request(Net::HTTP::Get.new(uri(path)))

  def post(path, body = nil)
    req = Net::HTTP::Post.new(uri(path))
    req.content_type = "application/json"
    req.body = JSON.generate(body || {})
    request(req)
  end

  def delete(path) = request(Net::HTTP::Delete.new(uri(path)))

  def get_bytes(path) = raw(Net::HTTP::Get.new(uri(path))).body.b

  # Deploys the fixture process under a fresh key and topic; returns [key, topic].
  def deploy_process(label)
    key = "rb-#{label}-#{SecureRandom.hex(4)}"
    topic = "topic-#{key}"
    bpmn = File.read(FIXTURE).gsub("__KEY__", key).gsub("__TOPIC__", topic)
    req = Net::HTTP::Post.new(uri("/deployment/create"))
    req.set_form([["deployment-name", key], ["data", bpmn, { filename: "#{key}.bpmn", content_type: "text/xml" }]], "multipart/form-data")
    deployment = request(req)
    (@deployments ||= []) << deployment["id"]
    [key, topic]
  end

  def start(key, variables: {}, business_key: nil)
    body = { "variables" => variables }
    body["businessKey"] = business_key if business_key
    post("/process-definition/key/#{key}/start", body)["id"]
  end

  def variables(process_instance_id) = get("/process-instance/#{process_instance_id}/variables?deserializeValues=false")

  def active_task_keys(process_instance_id) = get("/task?processInstanceId=#{process_instance_id}").map { |t| t["taskDefinitionKey"] }

  def external_task(process_instance_id) = get("/external-task?processInstanceId=#{process_instance_id}").first

  def incidents(process_instance_id) = get("/incident?processInstanceId=#{process_instance_id}")

  def cleanup
    (@deployments || []).each { |id| delete("/deployment/#{id}?cascade=true&skipCustomListeners=true") }
  end

  private

  def uri(path) = URI("#{@url}#{path}")

  def raw(req)
    uri = req.uri
    response = Net::HTTP.start(uri.host, uri.port, read_timeout: 60) { |http| http.request(req) }
    raise "#{req.method} #{req.path} -> #{response.code}: #{response.body}" unless response.is_a?(Net::HTTPSuccess)

    response
  end

  def request(req)
    body = raw(req).body.to_s
    body.empty? ? nil : JSON.parse(body)
  end
end
