-- Copyright 2026 the Operaton Extensions contributors
-- SPDX-License-Identifier: Apache-2.0

CREATE TABLE IF NOT EXISTS contracts (
    contract_no   VARCHAR(40) PRIMARY KEY,
    customer      VARCHAR(40) NOT NULL,
    source_file   VARCHAR(200) NOT NULL,
    size_bytes    BIGINT NOT NULL,
    registered_at TIMESTAMP NOT NULL DEFAULT now()
);
