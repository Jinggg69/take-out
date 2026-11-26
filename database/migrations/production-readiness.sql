-- Run against the selected database with a read-only account.
-- Output contains schema metadata and aggregate counts, without order or account values.
START TRANSACTION READ ONLY;
SELECT 'SERVER', VERSION(), @@sql_mode, @@time_zone, @@system_time_zone, DATABASE();

SELECT 'TABLE', table_name, engine, table_collation
FROM information_schema.tables
WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE'
ORDER BY table_name;

SELECT 'COLUMN', table_name, column_name, column_type, is_nullable, extra
FROM information_schema.columns WHERE table_schema = DATABASE()
ORDER BY table_name, ordinal_position;

SELECT 'INDEX', table_name, index_name, non_unique, seq_in_index, column_name, expression
FROM information_schema.statistics WHERE table_schema = DATABASE()
ORDER BY table_name, index_name, seq_in_index;

SELECT 'CONSTRAINT', table_name, constraint_name, constraint_type, enforced
FROM information_schema.table_constraints WHERE table_schema = DATABASE()
ORDER BY table_name, constraint_name;

SELECT 'TRIGGER', event_object_table, trigger_name, action_timing, event_manipulation
FROM information_schema.triggers WHERE trigger_schema = DATABASE()
ORDER BY event_object_table, trigger_name;

SELECT 'PAYMENT_ACCOUNT_TABLES', COUNT(*) INTO @audit_payment_label, @audit_payment_tables
FROM information_schema.tables WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE'
AND table_name IN ('payment_account', 'store_payment_account');
SELECT @audit_payment_label, @audit_payment_tables;

SELECT 'DISCOVERY_COLUMNS', COUNT(*) FROM information_schema.columns
WHERE table_schema = DATABASE() AND
  (table_name = 'tenant' AND column_name IN ('logo_url', 'introduction')
   OR table_name = 'store_settings' AND column_name = 'contact_phone');

SET @audit_sql = IF(
  @audit_payment_tables = 2 AND
  (SELECT COUNT(*) FROM information_schema.columns
   WHERE table_schema = DATABASE() AND table_name = 'orders'
   AND column_name IN ('payment_account_id','tenant_id','store_id')) = 3
  AND (SELECT COUNT(*) FROM information_schema.columns
       WHERE table_schema = DATABASE() AND table_name = 'payment_account'
       AND column_name IN ('id','tenant_id','store_id')) = 3,
  'SELECT ''ORDERS_UNBOUND_PAYMENT'', COUNT(*) FROM orders o LEFT JOIN payment_account a
     ON a.id=o.payment_account_id AND a.tenant_id=o.tenant_id AND a.store_id=o.store_id
   WHERE a.id IS NULL',
  'SELECT ''ORDERS_UNBOUND_PAYMENT'', ''CHECK_SCHEMA_FIRST''');
PREPARE audit_payment FROM @audit_sql;
EXECUTE audit_payment;
DEALLOCATE PREPARE audit_payment;

SET @audit_sql = IF(
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE()
   AND table_name='orders' AND column_name='payment_channel') = 1,
  'SELECT ''EXISTING_MOCK_ORDERS'', COUNT(*) FROM orders WHERE payment_channel=''MOCK''',
  'SELECT ''EXISTING_MOCK_ORDERS'', ''COLUMN_ABSENT''');
PREPARE audit_mock FROM @audit_sql;
EXECUTE audit_mock;
DEALLOCATE PREPARE audit_mock;
COMMIT;
