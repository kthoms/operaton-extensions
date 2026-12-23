-- Copyright 2026 the Operaton Extensions contributors
-- SPDX-License-Identifier: Apache-2.0

-- Idempotency keys of the Operaton CloudEvents connector (H2, PostgreSQL, MySQL, MariaDB, SQL Server, DB2).
-- Oracle: cloudevents-idempotency-oracle.sql. Run once in the engine's schema; the table name can be changed
-- (operaton.extensions.connector.cloudevents.inbound.idempotency.table-name).
--
-- STATE_   P = claimed, being processed; D = processed
-- RESULT_  what the first delivery produced (the process instance id)
-- EXPIRES_ epoch milliseconds: when the claim or the remembered key expires
CREATE TABLE OPERATON_CLOUDEVENTS_IDEMPOTENCY (
  ROUTE_ VARCHAR(64) NOT NULL,
  KEY_ VARCHAR(255) NOT NULL,
  STATE_ VARCHAR(1) NOT NULL,
  RESULT_ VARCHAR(255),
  EXPIRES_ BIGINT NOT NULL,
  PRIMARY KEY (ROUTE_, KEY_)
);
CREATE INDEX OPERATON_CLOUDEVENTS_IDEM_EXP ON OPERATON_CLOUDEVENTS_IDEMPOTENCY (EXPIRES_);
