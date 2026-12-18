from contextlib import contextmanager
import os
import re
import subprocess
import uuid
from pathlib import Path

DATABASE = Path(__file__).resolve().parents[1] / "database"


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


@contextmanager
def fresh_schema():
    schema = "index_test_" + uuid.uuid4().hex
    init = (DATABASE / "junzhou.sql").read_text(encoding="utf-8")
    init, count = re.subn(r"(?im)^\s*(?:CREATE DATABASE\b[^;]*;|USE\b[^;]*;)", "", init)
    if count != 2 or re.search(r"(?i)\bjunzhou_take_out\b", init):
        raise RuntimeError("Review initializer schema selection")
    mysql(f"CREATE DATABASE {schema};")
    try:
        mysql(init, schema)
        yield schema
    finally:
        mysql(f"DROP DATABASE {schema};")
