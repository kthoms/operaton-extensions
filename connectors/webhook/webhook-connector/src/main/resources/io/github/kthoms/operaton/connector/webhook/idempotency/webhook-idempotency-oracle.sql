-- Copyright 2026 the Operaton Extensions contributors
-- SPDX-License-Identifier: Apache-2.0

-- Idempotency keys of the Operaton webhook connector, Oracle. See webhook-idempotency.sql.
CREATE TABLE OPERATON_WEBHOOK_IDEMPOTENCY (
  ROUTE_ VARCHAR2(64) NOT NULL,
  KEY_ VARCHAR2(255) NOT NULL,
  STATE_ VARCHAR2(1) NOT NULL,
  RESULT_ VARCHAR2(255),
  EXPIRES_ NUMBER(19) NOT NULL,
  PRIMARY KEY (ROUTE_, KEY_)
);
CREATE INDEX OPERATON_WEBHOOK_IDEM_EXP ON OPERATON_WEBHOOK_IDEMPOTENCY (EXPIRES_);
