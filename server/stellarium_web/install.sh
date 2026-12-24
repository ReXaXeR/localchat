#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail

bundle_dir="$(cd "$(dirname "$0")" && pwd)"
root="$HOME/stellarium-web"
source_zip="${1:-}"
expected_zip='cd83d2e891d94869e99b4165f9322ccabac77f52959c7e4267349fe2120a3a8f'
fail() { printf 'SkyMap: %s\n' "$*" >&2; exit 1; }
[[ "$(uname -m)" == "aarch64" ]] || fail 'Требуется ARM64 (aarch64).'
[[ -f "$source_zip" ]] || fail 'Выберите или скачайте dist.zip в оболочке.'
command -v sha256sum >/dev/null || fail 'В Termux отсутствует sha256sum.'
cd "$bundle_dir"
sha256sum -c SHA256SUMS || fail 'Пакет сервера повреждён.'
printf '%s  %s\n' "$expected_zip" "$source_zip" | sha256sum -c - || fail 'Контрольная сумма SkyMap не совпала.'
if [[ -f "$root/server.pid" ]]; then bash "$bundle_dir/stellarium.sh" stop; fi
mkdir -p "$root/bin" "$root/data" "$root/logs"
cp "$bundle_dir/payload/stellarium-web-server" "$root/bin/stellarium-web-server"
cp "$bundle_dir/stellarium.sh" "$root/stellarium.sh"
cp "$source_zip" "$root/data/dist.zip.new"
mv -f "$root/data/dist.zip.new" "$root/data/dist.zip"
chmod 700 "$root/bin/stellarium-web-server" "$root/stellarium.sh"
printf 'SkyMap установлен. Запуск: ~/stellarium-web/stellarium.sh start\n'
