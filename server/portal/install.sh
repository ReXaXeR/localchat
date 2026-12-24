#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail
bundle_dir="$(cd "$(dirname "$0")" && pwd)"
root="$HOME/localchat-portal"
[[ "$(uname -m)" == "aarch64" ]] || { echo 'Для портала требуется ARM64.' >&2; exit 1; }
cd "$bundle_dir"
sha256sum -c SHA256SUMS
if [[ -f "$root/server.pid" ]]; then bash "$bundle_dir/portal.sh" stop; fi
mkdir -p "$root/bin" "$root/logs"
cp "$bundle_dir/payload/localchat-portal" "$root/bin/localchat-portal"
cp "$bundle_dir/portal.sh" "$root/portal.sh"
chmod 700 "$root/bin/localchat-portal" "$root/portal.sh"
printf 'Портал установлен. Запуск: ~/localchat-portal/portal.sh start\n'
