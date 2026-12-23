/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */

// Business database, separate from the engine database (PostgreSQL).
// Runs once when the MongoDB container is first created (docker-entrypoint-initdb.d, mongosh).
db = db.getSiblingDB('business');

db.customers.insertMany([
  { _id: 'C-1000', name: 'Alice Anderson', active: true, creditLimit: NumberDecimal('5000.00'), orderCount: 0, totalOrdered: NumberDecimal('0.00') },
  { _id: 'C-2000', name: 'Bob Baker', active: false, creditLimit: NumberDecimal('5000.00'), orderCount: 0, totalOrdered: NumberDecimal('0.00') },
  { _id: 'C-3000', name: 'Carol Clark', active: true, creditLimit: NumberDecimal('100.00'), orderCount: 0, totalOrdered: NumberDecimal('0.00') }
]);
db.orders.createIndex({ customerId: 1 });
