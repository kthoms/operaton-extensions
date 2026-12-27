-- Copyright 2026 the Operaton Extensions contributors
-- SPDX-License-Identifier: Apache-2.0

-- Idempotency keys of the Operaton webhook connector (H2, PostgreSQL, MySQL, MariaDB, SQL Server, DB2).
-- Oracle: webhook-idempotency-oracle.sql. Run once in the engine's schema; the table name can be changed
-- (operaton.extensions.connector.webhook.idempotency.table-name).
--
-- STATE_   P = claimed, being processed; D = processed
-- RESULT_  what the first delivery produced (the process instance id)
-- EXPIRES_ epoch milliseconds: when the claim or the remembered key expires
CREATE TABLE OPERATON_WEBHOOK_IDEMPOTENCY (
  ROUTE_ VARCHAR(64) NOT NULL,
  KEY_ VARCHAR(255) NOT NULL,
  STATE_ VARCHAR(1) NOT NULL,
  RESULT_ VARCHAR(255),
  EXPIRES_ BIGINT NOT NULL,
  PRIMARY KEY (ROUTE_, KEY_)
);
CREATE INDEX OPERATON_WEBHOOK_IDEM_EXP ON OPERATON_WEBHOOK_IDEMPOTENCY (EXPIRES_);
