#!/usr/bin/env bash
set -euo pipefail

bundle_dir="$(cd "$(dirname "$0")" && pwd)"
root="${LOCALCHAT_HOME:-$HOME/.local/share/localchat}"
cd "$bundle_dir"
sha256sum -c SHA256SUMS

case "$(uname -m)" in
  x86_64|amd64) arch=amd64 ;;
  aarch64|arm64) arch=arm64 ;;
  *) echo 'LocalChat поддерживает Linux x86-64 и ARM64.' >&2; exit 1 ;;
esac

if [[ -f "$root/matrix.pid" || -f "$root/web.pid" ]]; then
  bash "$bundle_dir/localchat.sh" stop
fi
# Previous HTTPS releases stored a local CA here. HTTP no longer uses it.
rm -f "$root/tls/ca.crt" "$root/tls/ca.key"
mkdir -p "$root/bin" "$root/data" "$root/logs"
cp "payload/tuwunel-$arch" "$root/bin/tuwunel"
cp "payload/localchat-web-$arch" "$root/bin/localchat-web"
chmod 700 "$root/bin/tuwunel" "$root/bin/localchat-web"
if [[ ! -f "$root/server-name" ]]; then
  suffix="$(od -An -N4 -tx1 /dev/urandom | tr -d ' \n')"
  printf 'localchat-%s.local\n' "$suffix" > "$root/server-name"
fi

cat > "$root/tuwunel.toml" <<EOF
[global]
server_name = "$(cat "$root/server-name")"
database_path = "$root/data"

[global.configuration]
error_on_unknown_opts = true

[global.http.listen]
address = ["127.0.0.1"]
port = [8008]

[global.federation]
enable = false

[global.rooms]
federate_by_default = false

[global.admin.room]
federate = false

[global.registration]
enable = true
yes_i_am_very_very_sure_i_want_an_open_registration_server_prone_to_abuse = true
EOF

cp "$bundle_dir/localchat.sh" "$root/localchat.sh"
chmod 700 "$root/localchat.sh"
"$root/localchat.sh" start
printf '\nНа другом устройстве открывайте адрес с IP сервера, не 127.0.0.1.\n'
printf 'Сертификат для HTTP-версии не нужен. Используйте доверенную локальную сеть.\n'
printf 'Имя участника вводите точно; короткое имя без @ и домена приводится к нижнему регистру.\n'
printf 'Подробная инструкция находится в README.md рядом с install.sh.\n'
