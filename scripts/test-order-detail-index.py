"""Verify order detail lookups on the complete MySQL schema and upgraded databases."""
from mysql_fixture import DATABASE, fresh_schema, mysql


def check_lookup(schema):
    plan = mysql("EXPLAIN SELECT * FROM order_detail WHERE order_id IN (11, 789) ORDER BY order_id, id;", schema)
    if "idx_order_detail_order" not in plan or "\tALL\t" in plan:
        raise AssertionError(f"Order detail lookup scans the full table: {plan}")
    assert mysql("SELECT COUNT(*) FROM order_detail WHERE order_id IN (11,789);", schema) == "2"


def main():
    with fresh_schema() as schema:
        mysql("INSERT INTO order_detail(order_id,amount) WITH RECURSIVE seq(n) AS "
              "(SELECT 1 UNION ALL SELECT n+1 FROM seq WHERE n < 1000) SELECT n,10 FROM seq;"
              "ANALYZE TABLE order_detail;", schema)
        check_lookup(schema)
        migration = (DATABASE / "migrations/20261218_02_order_detail_index.sql").read_text(encoding="utf-8")
        mysql("ALTER TABLE order_detail DROP INDEX idx_order_detail_order;", schema)
        mysql(migration, schema)
        mysql(migration, schema)
        check_lookup(schema)
        mysql("ALTER TABLE order_detail RENAME INDEX idx_order_detail_order TO existing_order_lookup;", schema)
        mysql(migration, schema)
        assert mysql("SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() "
                     "AND table_name='order_detail' AND column_name='order_id' AND seq_in_index=1;", schema) == "1"
        assert mysql("SELECT COUNT(*) FROM order_detail;", schema) == "1000"
    print("PASS: fresh and upgraded schemas use indexed lookups and retain existing equivalent indexes")


if __name__ == "__main__":
    main()
