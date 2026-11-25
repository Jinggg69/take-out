#!/usr/bin/env bash
set -euo pipefail
base=/opt/junzhou
here=$(cd "$(dirname "$0")" && pwd)
bundle=$(cd "$here/../.." && pwd)
[[ $EUID == 0 && -d "$base/releases" ]] || { echo "Run setup.sh first and run as root" >&2; exit 1; }
exec 9>"$base/.release.lock"
flock -n 9 || { echo "Another deployment is running" >&2; exit 1; }
tmp=$(mktemp -d "$base/.stage.XXXXXXXX")
trap 'rm -rf -- "$tmp"' EXIT

point_to() {
    ln -s "$1" "$tmp/link"
    mv -Tf "$tmp/link" "$base/$2"
}
restart_and_check() {
    systemctl restart junzhou.service || return 1
    for ((i=0;i<30;i++)); do
        if bash "$base/current/deploy/linux/healthcheck.sh" backend; then return 0; fi
        sleep 2
    done
    return 1
}
action=${1:-}
case "$action" in
    install|activate)
        id=${2:?Release ID required}
        [[ $id =~ ^[[:alnum:]][[:alnum:]._-]{0,79}$ ]] || exit 2
        target="$base/releases/$id"
        if [[ $action == install ]]; then
            if [[ -e "$target" ]]; then
                cmp "$target/SHA256SUMS" "$bundle/SHA256SUMS" || { echo "Release ID already used" >&2; exit 1; }
            else
                mkdir "$tmp/package"
                cp -R "$bundle"/{backend,admin,deploy,release.json,SHA256SUMS} "$tmp/package/"
                (cd "$tmp/package" && sha256sum --strict -c SHA256SUMS >/dev/null)
                chmod -R a+rX "$tmp/package"
                chmod 0755 "$tmp/package"
                mv -T "$tmp/package" "$target"
            fi
        fi ;;
    rollback) target=$(readlink -e "$base/previous") || { echo "No previous release" >&2; exit 1; } ;;
    *) echo "Usage: release.sh install ID | activate ID | rollback" >&2; exit 2 ;;
esac
target=$(readlink -e "$target") || { echo "Release directory is missing" >&2; exit 1; }
[[ -d "$target" && "$target" == "$base/releases/"* ]] || exit 1
(cd "$target" && sha256sum --strict -c SHA256SUMS >/dev/null)
old=$(readlink -e "$base/current" || true)
point_to "$target" current
if restart_and_check; then
    if [[ -n "$old" && "$old" != "$target" ]]; then point_to "$old" previous; fi
    echo "Active release: $target"
else
    if [[ -n "$old" && "$old" != "$target" ]]; then
        point_to "$old" current
        restart_and_check || { echo "Previous release also failed; inspect journalctl -u junzhou" >&2; exit 1; }
        echo "Restored $old" >&2
    else
        systemctl stop junzhou.service
        if [[ -z "$old" ]]; then unlink "$base/current"; fi
    fi
    exit 1
fi
