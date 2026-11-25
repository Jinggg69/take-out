#!/usr/bin/env bash
set -euo pipefail
domain=${1:?Usage: bash setup.sh your.api.domain}
if [[ $EUID != 0 || ! $domain =~ ^([[:alnum:]]([[:alnum:]-]*[[:alnum:]])?\.)+[[:alpha:]]{2,63}$ ]]; then
    echo "Run as root with a DNS hostname" >&2
    exit 1
fi
here=$(cd "$(dirname "$0")" && pwd)
command -v python3 curl flock sha256sum systemctl nginx >/dev/null
/usr/bin/java -version 2>&1 | grep -E 'version "(21|2[2-9]|[3-9][0-9])\.' >/dev/null || { echo "Java 21+ required at /usr/bin/java" >&2; exit 1; }
getent group junzhou >/dev/null || groupadd --system junzhou
id junzhou >/dev/null 2>&1 || useradd --system --gid junzhou --no-create-home --shell /usr/sbin/nologin junzhou
install -d -m 0755 /opt/junzhou /opt/junzhou/releases
install -d -o root -g junzhou -m 0750 /etc/junzhou
install -d -m 0700 /etc/junzhou/tls
if [[ ! -e /etc/junzhou/junzhou.env ]]; then
    install -o root -g root -m 0600 "$here/../config/junzhou.env.example" /etc/junzhou/junzhou.env
fi
if [[ ! -e /etc/junzhou/application-prod.yml ]]; then
    install -o root -g junzhou -m 0640 "$here/../config/application-prod.yml" /etc/junzhou/application-prod.yml
fi
sed "s/__DOMAIN__/$domain/g" "$here/nginx.conf.in" > /etc/junzhou/nginx.conf
install -m 0644 "$here/junzhou.service" /etc/systemd/system/junzhou.service
systemctl daemon-reload
systemctl enable junzhou.service
echo "Fill /etc/junzhou/junzhou.env and supply TLS files. Continue with the release guide."
