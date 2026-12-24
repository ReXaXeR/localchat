#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail
root="$HOME/localchat"
pid_file="$root/server.pid"
mdns_pid_file="$root/mdns.pid"
web_pid_file="$root/web.pid"

local_address() {
  local found
  found="$(ip -o -4 addr show up 2>/dev/null | awk '$2 !~ /^(lo|tun|rmnet)/ {split($4, a, "/"); print a[1]; exit}')" || true
  if [[ -z "$found" ]]; then found="$(getprop dhcp.wlan0.ipaddress 2>/dev/null)"; fi
  printf '%s' "$found"
}

owned() {
  [[ "$1" =~ ^[1-9][0-9]+$ && "/proc/$1/exe" -ef "$root/bin/$2" ]]
}
find_owned() {
  local pid
  for pid in $(pidof "$1" 2>/dev/null || true) $(/system/bin/ps -A -o PID,NAME 2>/dev/null | awk -v name="$1" '$2 == name {print $1}'); do
    if owned "$pid" "$1"; then printf '%s' "$pid"; return; fi
  done
  return 0
}
matrix_process() { find_owned tuwunel; }
web_process() { find_owned localchat-web; }
running_pid_file() {
  local file="$1" pid
  [[ -f "$file" ]] || return 1
  pid="$(cat "$file")"
  if [[ "$file" == "$web_pid_file" ]]; then owned "$pid" localchat-web; else owned "$pid" tuwunel; fi
}

stop_process() {
  local pid="$1" attempt
  owned "$pid" "$2" || return 0
  kill -TERM "$pid" 2>/dev/null || true
  for ((attempt=0; attempt<10; attempt++)); do
    owned "$pid" "$2" || return 0
    sleep 1
  done
  owned "$pid" "$2" || return 0
  kill -KILL "$pid" 2>/dev/null || true
}

matrix_ready() {
  python -c 'import urllib.request; urllib.request.urlopen("http://127.0.0.1:8008/_matrix/client/versions", timeout=1).close()' >/dev/null 2>&1
}

stored_process() {
  running_pid_file "$pid_file"
}

case "${1:-}" in
  start)
    existing="$(matrix_process)"
    if [[ -n "$existing" ]] || stored_process || matrix_ready; then
      if [[ -n "$existing" ]]; then echo "$existing" > "$pid_file"; fi
      echo 'Сервер уже запущен.'
    else
      rm -f "$pid_file"
      proot-distro login localchat --bind "$root:/root/localchat" -- /root/localchat/bin/tuwunel -c /root/localchat/tuwunel.toml > "$root/logs/server.log" 2>&1 &
      echo $! > "$pid_file"
    fi
    ready=0
    for ((attempt=0; attempt<60; attempt++)); do
      if matrix_ready; then
        ready=1
        break
      fi
      if [[ -z "$(matrix_process)" ]] && ! kill -0 "$(cat "$pid_file" 2>/dev/null)" 2>/dev/null && ((attempt > 5)); then break; fi
      sleep 1
    done
    if ((ready == 0)); then
      echo 'Matrix API не запустился. Последние строки журнала:' >&2
      tail -n 30 "$root/logs/server.log" >&2
      echo 'Если телефон только что перезагружен: разблокируйте экран, откройте Termux и повторите start.' >&2
      exit 1
    fi
    actual="$(matrix_process)"
    if [[ -n "$actual" ]]; then echo "$actual" > "$pid_file"; fi
    if ! running_pid_file "$web_pid_file" && [[ -z "$(web_process)" ]]; then
      "$root/bin/localchat-web" > "$root/logs/web.log" 2>&1 &
      echo $! > "$web_pid_file"
    elif [[ -n "$(web_process)" ]]; then
      web_pid="$(web_process)"
      echo "$web_pid" > "$web_pid_file"
    fi
    web_ready=0
    for ((attempt=0; attempt<10; attempt++)); do
      if python -c 'import urllib.request; urllib.request.urlopen("http://127.0.0.1:8009/", timeout=1).close()' >/dev/null 2>&1; then
        web_ready=1
        break
      fi
      sleep 1
    done
    if ((web_ready == 0)); then
      echo 'Веб-чат не открыл локальный порт 8009. Последние строки журнала:' >&2
      tail -n 30 "$root/logs/web.log" >&2
      echo 'Разблокируйте экран, откройте Termux и повторите start.' >&2
      exit 1
    fi
    "$0" address
    ;;
  stop)
    for file in "$mdns_pid_file" "$web_pid_file" "$pid_file"; do
      if [[ -f "$file" ]]; then
        case "$file" in
          "$pid_file") name=tuwunel ;;
          "$web_pid_file") name=localchat-web ;;
          *) name=localchat-mdns ;;
        esac
        stop_process "$(cat "$file")" "$name"
        rm -f "$file"
      fi
    done
    stop_process "$(matrix_process)" tuwunel
    stop_process "$(web_process)" localchat-web
    if matrix_ready || [[ -n "$(web_process)" ]]; then
      echo 'Не удалось остановить все процессы LocalChat.' >&2
      exit 1
    fi
    echo 'LocalChat остановлен.'
    ;;
  backup|restore|registration-open|registration-close)
    umask 077
    [[ -d "$root/data" && -s "$root/server-name" ]] || exit 2
    if matrix_ready || [[ -n "$(matrix_process)" || -f "$pid_file" || -f "$web_pid_file" ]]; then
      echo 'Сначала остановите сервисы.' >&2
      exit 1
    fi
    copies="$HOME/localchat-backups"
    mkdir -p "$copies"
    case "$1" in
      backup)
        snapshot="$(mktemp -d "$copies/snapshot.XXXXXXXX")"
        cp -a "$root/data" "$root/server-name" "$root/tuwunel.toml" "$snapshot/"
        (cd "$snapshot" && find data server-name tuwunel.toml -type f -exec sha256sum {} + > SHA256SUMS && sha256sum -c SHA256SUMS >/dev/null)
        printf '%s\n' "$snapshot" > "$copies/latest.new"
        mv "$copies/latest.new" "$copies/latest"
        echo "Копия создана: $snapshot"
        ;;
      restore)
        [[ -s "$copies/latest" ]] || { echo 'Нет резервной копии.' >&2; exit 1; }
        snapshot="$(cat "$copies/latest")"
        [[ "$snapshot" == "$copies"/snapshot.* && -d "$snapshot/data" ]] || exit 1
        (cd "$snapshot" && sha256sum -c SHA256SUMS >/dev/null)
        stage="$(mktemp -d "$HOME/localchat-restore.XXXXXXXX")"
        cp -a "$root/bin" "$root/localchat.sh" "$stage/"
        mkdir -p "$stage/logs"
        cp -a "$snapshot/data" "$snapshot/server-name" "$snapshot/tuwunel.toml" "$stage/"
        (cd "$stage" && sha256sum -c "$snapshot/SHA256SUMS" >/dev/null)
        previous="$(mktemp -d "$copies/previous.XXXXXXXX")"
        mv "$root" "$previous/localchat"
        mv "$stage" "$root" || { mv "$previous/localchat" "$root"; exit 1; }
        echo "Восстановлено. Предыдущие данные: $previous/localchat"
        ;;
      registration-*)
        mode=false
        if [[ "$1" == registration-open ]]; then mode=true; fi
        sed -i "/^\[global.registration\]/,/^\[/s/^enable = .*/enable = $mode/" "$root/tuwunel.toml"
        echo "Регистрация: $mode"
        ;;
    esac
    ;;
  status)
    if matrix_ready; then
      echo 'LocalChat работает.'
    else
      echo 'LocalChat остановлен.'
    fi
    if curl --noproxy "*" -fsS --max-time 2 http://127.0.0.1:8009/ >/dev/null 2>&1; then
      echo 'Веб-чат работает.'
    else
      echo 'Веб-чат остановлен.'
    fi
    ;;
  address)
    address="${LOCALCHAT_IP:-$(local_address)}"
    if [[ -z "$address" ]]; then address="$("$root/bin/localchat-web" --print-ip 2>/dev/null)"; fi
    if [[ -n "$address" ]]; then
      printf 'Чат: http://%s:8009\n' "$address"
    else
      echo 'Не удалось определить IP. Проверьте Wi-Fi и введите адрес телефона вручную.'
    fi
    ;;
  *) echo 'Использование: localchat.sh {start|stop|status|address}' >&2; exit 2 ;;
esac
