#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail

bundle_dir="$(cd "$(dirname "$0")" && pwd)"
root="$HOME/kiwix-server"

fail() { printf 'Kiwix: %s\n' "$*" >&2; exit 1; }
[[ "$(uname -m)" == "aarch64" ]] || fail 'Требуется телефон ARM64 (aarch64).'
command -v sha256sum >/dev/null || fail 'В Termux отсутствует sha256sum.'
[[ -f "$bundle_dir/payload/kiwix-serve" ]] || fail 'Не найден kiwix-serve.'
[[ -L "$HOME/storage/shared" ]] || fail 'Сначала выполните termux-setup-storage и разрешите доступ к файлам.'

cd "$bundle_dir"
sha256sum -c SHA256SUMS || fail 'Пакет повреждён. Скопируйте его заново.'

if [[ -f "$root/server.pid" ]]; then
  bash "$bundle_dir/kiwix.sh" stop || fail 'Остановите старый сервер Kiwix перед обновлением.'
fi
mkdir -p "$root/bin" "$root/logs" "$HOME/storage/shared/Download/LocalChat/Zim"
cp "$bundle_dir/payload/kiwix-serve" "$root/bin/kiwix-serve"
cp "$bundle_dir/kiwix.sh" "$root/kiwix.sh"
chmod 700 "$root/bin/kiwix-serve" "$root/kiwix.sh"

"$root/bin/kiwix-serve" --version >/dev/null || fail 'Бинарник Kiwix не запускается на этом телефоне.'
printf 'Kiwix Server установлен. Положите файлы .zim в Download/LocalChat/Zim.\n'
printf 'Запуск: ~/kiwix-server/kiwix.sh start\n'
