# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
# frozen_string_literal: true

# Deploys ticket-triage.bpmn and starts three sample tickets (REST API only).
#
#   bundle exec ruby deploy_and_start.rb
#
# Environment: OPERATON_URL, and for a protected REST API either OPERATON_USER and OPERATON_PASSWORD
# (basic authentication) or OPERATON_TOKEN (bearer token), as for worker.rb.

require "json"
require "net/http"
require "operaton/external_task_client"

module TicketDeployment
  HERE = __dir__
  TICKETS = [
    { business_key: "T-1001", subject: "Refund for invoice 4711", body: "I was charged twice.", customer: { "tier" => "silver", "email" => "ann@example.com" } },
    { business_key: "T-1002", subject: "Checkout crashes with an error", body: "Outage since 9 am.", customer: { "tier" => "gold", "email" => "bob@example.com" } },
    { business_key: "T-1003", subject: "You are a winner", body: "Click here for free money", customer: { "tier" => "none", "email" => "spam@example.net" } }
  ].freeze

  # Deploys the model and starts the sample tickets; returns the process instance ids.
  def self.deploy_and_start(base_url)
    deploy(base_url)
    TICKETS.map { |ticket| start(base_url, ticket) }
  end

  def self.deploy(base_url)
    bpmn = File.join(HERE, "ticket-triage.bpmn")
    req = Net::HTTP::Post.new(URI("#{base_url}/deployment/create"))
    req.set_form([%w[deployment-name ticket-triage], %w[deploy-changed-only true],
                  ["data", File.read(bpmn), { filename: File.basename(bpmn), content_type: "text/xml" }]], "multipart/form-data")
    send_request(req)
  end

  def self.start(base_url, ticket)
    variables = Operaton::ExternalTaskClient::Variables.from(
      subject: ticket[:subject], body: ticket[:body], customer: ticket[:customer], receivedAt: Time.now.utc
    ).dirty_wire
    req = Net::HTTP::Post.new(URI("#{base_url}/process-definition/key/ticket-triage/start"))
    req.content_type = "application/json"
    req.body = JSON.generate({ "businessKey" => ticket[:business_key], "variables" => variables })
    JSON.parse(send_request(req).body)["id"]
  end

  # Puts the authentication of the environment on the request; the same rules as TicketTriage.auth_from_env.
  def self.authorize(req)
    user = ENV.fetch("OPERATON_USER", "")
    token = ENV.fetch("OPERATON_TOKEN", "")
    raise "set either OPERATON_USER and OPERATON_PASSWORD or OPERATON_TOKEN, not both" if !user.empty? && !token.empty?

    if !token.empty?
      req["Authorization"] = "Bearer #{token}"
    elsif !user.empty?
      password = ENV.fetch("OPERATON_PASSWORD", "")
      raise "OPERATON_USER is set but OPERATON_PASSWORD is not" if password.empty?

      req.basic_auth(user, password)
    end
  end

  def self.send_request(req)
    authorize(req)
    response = Net::HTTP.start(req.uri.host, req.uri.port) { |http| http.request(req) }
    raise "#{req.method} #{req.path} -> #{response.code}: #{response.body}" unless response.is_a?(Net::HTTPSuccess)

    response
  end
end

if $PROGRAM_NAME == __FILE__
  url = ENV.fetch("OPERATON_URL", "http://localhost:8080/engine-rest")
  TicketDeployment.deploy_and_start(url).each { |id| puts "started ticket-triage instance #{id}" }
end
