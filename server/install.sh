#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail

bundle_dir="$(cd "$(dirname "$0")" && pwd)"
install_dir="$HOME/localchat"
payload="$bundle_dir/payload"

fail() { printf 'LocalChat: %s\n' "$*" >&2; exit 1; }
[[ "$(uname -m)" == "aarch64" ]] || fail 'Требуется телефон ARM64 (aarch64).'
[[ -d "$payload" ]] || fail 'Не найдена папка payload.'
command -v sha256sum >/dev/null || fail 'В Termux отсутствует sha256sum.'

cd "$bundle_dir"
sha256sum -c SHA256SUMS || fail 'Пакет повреждён. Повторите перенос архива.'

if ! command -v proot-distro >/dev/null; then
  mapfile -t packages < <(find "$payload/termux-packages" -maxdepth 1 -name '*.deb' -type f | sort)
  ((${#packages[@]})) || fail 'Нет локальных пакетов Termux.'
  dpkg --force-confdef --force-confold -i "${packages[@]}" </dev/null || fail 'Не удалось установить локальные пакеты Termux.'
  dpkg --audit || fail 'Пакеты Termux установлены не полностью.'
fi

rootfs=''
for candidate in "$payload/debian-rootfs.tar.gz" "$payload/debian-rootfs.tar.xz"; do
  if [[ -f "$candidate" ]]; then rootfs="$candidate"; break; fi
done
[[ -n "$rootfs" ]] || fail 'Нет образа Debian ARM64.'
if ! proot-distro login localchat -- /bin/true >/dev/null 2>&1; then
  proot-distro install --name localchat "$rootfs"
fi

if [[ -f "$install_dir/server.pid" || -f "$install_dir/web.pid" ]]; then
  bash "$bundle_dir/localchat.sh" stop
fi
# Previous HTTPS releases stored a local CA here. HTTP no longer uses it.
rm -f "$install_dir/tls/ca.crt" "$install_dir/tls/ca.key"
mkdir -p "$install_dir/bin" "$install_dir/data" "$install_dir/logs"
cp "$payload/tuwunel" "$install_dir/bin/tuwunel"
cp "$payload/localchat-mdns" "$install_dir/bin/localchat-mdns"
cp "$payload/localchat-web-arm64" "$install_dir/bin/localchat-web"
chmod 700 "$install_dir/bin/tuwunel" "$install_dir/bin/localchat-mdns" "$install_dir/bin/localchat-web"

if [[ ! -f "$install_dir/server-name" ]]; then
  suffix="$(od -An -N4 -tx1 /dev/urandom | tr -d ' \n')"
  printf 'localchat-%s.local\n' "$suffix" > "$install_dir/server-name"
fi
server_name="$(cat "$install_dir/server-name")"

registration=true
if [[ -f "$install_dir/tuwunel.toml" ]] && grep -A1 '^\[global.registration\]' "$install_dir/tuwunel.toml" | grep -q '^enable = false'; then registration=false; fi
cat > "$install_dir/tuwunel.toml" <<EOF
[global]
server_name = "$server_name"
database_path = "/root/localchat/data"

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
enable = $registration
yes_i_am_very_very_sure_i_want_an_open_registration_server_prone_to_abuse = true
EOF

cp "$bundle_dir/localchat.sh" "$install_dir/localchat.sh"
chmod 700 "$install_dir/localchat.sh"
printf '\nLocalChat установлен. Сервер: %s\n' "$server_name"
printf 'Запуск: ~/localchat/localchat.sh start\n'
if [[ "${LOCALCHAT_SKIP_START:-0}" != 1 ]]; then
  "$install_dir/localchat.sh" start
else
  printf 'Сервер подготовлен. Оболочка запустит его после установки всех выбранных пакетов.\n'
fi
printf '\nНа другом устройстве открывайте адрес с IP телефона, не 127.0.0.1.\n'
printf 'Сертификат для HTTP-версии не нужен. Используйте доверенную локальную сеть.\n'
printf 'Имя участника вводите точно; короткое имя без @ и домена приводится к нижнему регистру.\n'
printf 'После перезагрузки телефона разблокируйте его, откройте Termux и выполните команду запуска.\n'
printf 'Подробная инструкция находится в README.md рядом с install.sh.\n'
