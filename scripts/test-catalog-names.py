"""Test new and upgraded catalog indexes in a disposable localhost MySQL schema."""
from mysql_fixture import DATABASE, fresh_schema, mysql

MIGRATION = DATABASE / "migrations/20261218_01_catalog_names.sql"
TABLES = ("category", "dish", "setmeal")


def check_names(schema):
    mysql("INSERT INTO tenant(id,code,name) VALUES (901,'shop-a','甲'),(902,'shop-b','乙');", schema)
    for tenant in (901, 902):
        category = tenant * 1000
        statements = [
            f"INSERT INTO category(id,tenant_id,name,type) VALUES ({category},{tenant},'招牌',1);",
            *[f"INSERT INTO {table}(tenant_id,category_id,name,price) "
              f"VALUES ({tenant},{category},'招牌',18);" for table in ("dish", "setmeal")]
        ]
        for statement in statements:
            mysql(statement, schema)
        mysql(f"INSERT INTO category(tenant_id,name,type) VALUES ({tenant},'招牌',1);", schema, "ERROR 1062")
        for statement in statements[1:]:
            mysql(statement, schema, "ERROR 1062")
        for table in TABLES:
            assert mysql(f"SELECT count(*) FROM {table} WHERE tenant_id={tenant} AND name='招牌';", schema) == "1"


def verify(upgrade):
    with fresh_schema() as schema:
        if upgrade:
            migration = MIGRATION.read_text(encoding="utf-8")
            for table in TABLES:
                mysql(f"ALTER TABLE {table} DROP INDEX idx_{table}_name, "
                      f"ADD UNIQUE INDEX idx_{table}_name(name);", schema)
            snapshot = " ".join(f"SELECT * FROM {table} ORDER BY id;" for table in TABLES)
            before = mysql(snapshot, schema)
            mysql("ALTER TABLE setmeal DROP INDEX idx_setmeal_name, ADD INDEX idx_setmeal_name(name);", schema)
            mysql(migration, schema, "ERROR 1644")
            mysql("ALTER TABLE setmeal DROP INDEX idx_setmeal_name, ADD UNIQUE INDEX idx_setmeal_name(name);", schema)
            mysql(migration, schema)
            mysql(migration, schema)
            assert before == mysql(snapshot, schema), "Migration modified catalog rows"
        check_names(schema)
        mysql(MIGRATION.read_text(encoding="utf-8"), schema)


if __name__ == "__main__":
    verify(False)
    print("PASS: fresh catalog permits same names across tenants only")
    verify(True)
    print("PASS: existing catalog upgraded without data loss, invalid index rejected, rerun safe")
