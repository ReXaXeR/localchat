#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail

root="$HOME/kiwix-server"
pid_file="$root/server.pid"
zim_dir="$HOME/storage/shared/Download/LocalChat/Zim"

server_pid() {
  local pid
  [[ -f "$pid_file" ]] || return 0
  pid="$(cat "$pid_file")"
  if [[ "$pid" =~ ^[1-9][0-9]+$ && "/proc/$pid/exe" -ef "$root/bin/kiwix-serve" ]]; then
    printf '%s' "$pid"
  else
    rm -f "$pid_file"
  fi
}
ready() {
  curl --noproxy '*' --silent --show-error --fail --max-time 2 http://127.0.0.1:8010/ >/dev/null 2>&1
}

local_address() {
  local found
  found="$(ip -o -4 addr show up 2>/dev/null | awk '$2 !~ /^(lo|tun|rmnet)/ {split($4, a, "/"); print a[1]; exit}')" || true
  if [[ -z "$found" ]]; then found="$(getprop dhcp.wlan0.ipaddress 2>/dev/null)"; fi
  printf '%s' "$found"
}

case "${1:-}" in
  start)
    [[ -x "$root/bin/kiwix-serve" ]] || { echo 'Сначала установите Kiwix Server.' >&2; exit 2; }
    [[ -d "$zim_dir" ]] || { echo 'Нет папки ZIM. Выполните termux-setup-storage.' >&2; exit 2; }
    if ! find "$zim_dir" -maxdepth 1 -type f -iname '*.zim' -print -quit | grep -q .; then
      echo 'Kiwix: нужен ZIM-файл.'
      exit 0
    fi
    if [[ -z "$(server_pid)" ]] && ! ready; then
      mkdir -p "$root/logs"
      "$root/bin/kiwix-serve" --address=ipv4 --port=8010 "$zim_dir" > "$root/logs/server.log" 2>&1 &
      echo $! > "$pid_file"
    fi
    for ((attempt=0; attempt<30; attempt++)); do
      if ready; then
        actual="$(server_pid)"
        if [[ -n "$actual" ]]; then echo "$actual" > "$pid_file"; fi
        "$0" address || true
        exit 0
      fi
      [[ -n "$(server_pid)" ]] || break
      sleep 1
    done
    echo 'Kiwix Server не запустился. Последние строки журнала:' >&2
    tail -n 30 "$root/logs/server.log" >&2 || true
    exit 1
    ;;
  stop)
    pid="$(server_pid)"
    if [[ -n "$pid" ]]; then
      kill -TERM "$pid" 2>/dev/null || true
      for ((attempt=0; attempt<10; attempt++)); do
        kill -0 "$pid" 2>/dev/null || break
        sleep 1
      done
      if [[ "$(server_pid)" == "$pid" ]]; then kill -KILL "$pid" 2>/dev/null || true; fi
    fi
    rm -f "$pid_file"
    if ready; then echo 'Не удалось остановить Kiwix Server.' >&2; exit 1; fi
    echo 'Kiwix Server остановлен.'
    ;;
  status)
    if ready; then echo 'Kiwix Server работает.'; elif [[ -d "$zim_dir" ]] && ! find "$zim_dir" -maxdepth 1 -type f -iname '*.zim' -print -quit | grep -q .; then echo 'Kiwix: нужен ZIM-файл.'; else echo 'Kiwix Server остановлен.'; fi
    ;;
  address)
    address="${LOCALCHAT_IP:-$(local_address)}"
    if [[ -n "$address" ]]; then
      printf 'Kiwix: http://%s:8010\n' "$address"
    else
      echo 'Не удалось определить IP. Проверьте Wi-Fi.' >&2
      exit 1
    fi
    ;;
  *) echo 'Использование: kiwix.sh {start|stop|status|address}' >&2; exit 2 ;;
esac
