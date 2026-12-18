"""Test new and upgraded catalog indexes in a disposable localhost MySQL schema."""
import os
import re
import subprocess
import uuid
from pathlib import Path

DATABASE = Path(__file__).resolve().parents[1] / "database"
MIGRATION = DATABASE / "migrations/20261218_01_catalog_names.sql"
TABLES = ("category", "dish", "setmeal")


def mysql(query, schema=None, error=None):
    port = int(os.environ["CATALOG_MYSQL_PORT"])
    args = ["mysql", "--no-defaults", "--no-login-paths", "--protocol=tcp", "-h127.0.0.1",
            f"-P{port}", "-u" + os.environ["CATALOG_MYSQL_USER"], "--default-character-set=utf8mb4", "-BN"]
    if schema:
        args.append("--database=" + schema)
    env = dict(os.environ, MYSQL_PWD=os.environ.get("CATALOG_MYSQL_PASSWORD", ""))
    result = subprocess.run(args, input=query.encode(), env=env, capture_output=True)
    stderr = result.stderr.decode(errors="replace")
    if error is not None:
        if result.returncode == 0 or error not in stderr:
            raise AssertionError(f"Expected {error} but received {stderr}")
    elif result.returncode:
        raise AssertionError(stderr)
    return result.stdout.decode().strip()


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
    schema = "catalog_names_" + uuid.uuid4().hex
    init = (DATABASE / "junzhou.sql").read_text(encoding="utf-8")
    init, count = re.subn(r"(?im)^\s*(?:CREATE DATABASE\b[^;]*;|USE\b[^;]*;)", "", init)
    if count != 2 or re.search(r"(?i)\bjunzhou_take_out\b", init):
        raise RuntimeError("Review initializer schema selection")
    mysql(f"CREATE DATABASE {schema};")
    try:
        mysql(init, schema)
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
    finally:
        mysql(f"DROP DATABASE {schema};")


if __name__ == "__main__":
    verify(False)
    print("PASS: fresh catalog permits same names across tenants only")
    verify(True)
    print("PASS: existing catalog upgraded without data loss, invalid index rejected, rerun safe")
