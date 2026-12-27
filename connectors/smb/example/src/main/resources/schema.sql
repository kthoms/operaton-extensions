-- Copyright 2026 the Operaton Extensions contributors
-- SPDX-License-Identifier: Apache-2.0

CREATE TABLE IF NOT EXISTS payroll_line (
    period       VARCHAR(7)   NOT NULL,
    employee_id  VARCHAR(20)  NOT NULL,
    employee     VARCHAR(100) NOT NULL,
    amount_cents BIGINT       NOT NULL CHECK (amount_cents > 0),
    PRIMARY KEY (period, employee_id)
);

-- demo data: three payroll runs
INSERT INTO payroll_line (period, employee_id, employee, amount_cents) VALUES
    ('2026-12', 'E-001', 'alice', 420000),
    ('2026-12', 'E-002', 'bob', 385050),
    ('2026-12', 'E-003', 'carol', 510000),
    ('2026-11', 'E-001', 'alice', 420000),
    ('2026-11', 'E-002', 'bob', 385050),
    ('2026-10', 'E-001', 'alice', 420000),
    ('2026-10', 'E-002', 'bob', 385050)
ON CONFLICT DO NOTHING;
