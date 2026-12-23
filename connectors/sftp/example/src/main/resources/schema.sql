-- Copyright 2026 the Operaton Extensions contributors
-- SPDX-License-Identifier: Apache-2.0

CREATE TABLE IF NOT EXISTS orders (
    order_id    VARCHAR(40) PRIMARY KEY,
    customer    VARCHAR(100) NOT NULL,
    sku         VARCHAR(40) NOT NULL,
    quantity    INTEGER NOT NULL,
    source_file VARCHAR(200) NOT NULL,
    imported_at TIMESTAMP NOT NULL DEFAULT now()
);
