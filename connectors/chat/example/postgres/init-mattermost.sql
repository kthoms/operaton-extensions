-- Copyright 2026 the Operaton Extensions contributors
-- SPDX-License-Identifier: Apache-2.0

-- the example shares one PostgreSQL server: Operaton uses the database "operaton", Mattermost this one
CREATE USER mattermost WITH PASSWORD 'mattermost';
CREATE DATABASE mattermost OWNER mattermost;
