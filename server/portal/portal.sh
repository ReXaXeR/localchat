#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail
root="$HOME/localchat-portal"
pid_file="$root/server.pid"
server_pid() {
  local pid
  [[ -f "$pid_file" ]] || return 0
  pid="$(cat "$pid_file")"
  if [[ "$pid" =~ ^[1-9][0-9]+$ && "/proc/$pid/exe" -ef "$root/bin/localchat-portal" ]]; then
    printf '%s' "$pid"
  else
    rm -f "$pid_file"
  fi
}
ready() { curl --noproxy '*' --silent --fail --max-time 2 http://127.0.0.1:8012/api/services >/dev/null 2>&1; }
local_address() {
  local found
  found="$(ip -o -4 addr show up 2>/dev/null | awk '$2 !~ /^(lo|tun|rmnet)/ {split($4, a, "/"); print a[1]; exit}')" || true
  if [[ -z "$found" ]]; then found="$(getprop dhcp.wlan0.ipaddress 2>/dev/null)"; fi
  printf '%s' "$found"
}
case "${1:-}" in
  start)
    [[ -x "$root/bin/localchat-portal" ]] || { echo 'Сначала установите портал.' >&2; exit 2; }
    if [[ -z "$(server_pid)" ]] && ! ready; then
      "$root/bin/localchat-portal" -port 8012 > "$root/logs/server.log" 2>&1 &
      echo $! > "$pid_file"
    fi
    for ((attempt=0; attempt<15; attempt++)); do
      if ready; then "$0" address || true; exit 0; fi
      [[ -n "$(server_pid)" ]] || break
      sleep 1
    done
    tail -n 30 "$root/logs/server.log" >&2 || true
    exit 1
    ;;
  stop)
    pid="$(server_pid)"
    if [[ -n "$pid" ]]; then
      kill -TERM "$pid" 2>/dev/null || true
      for ((attempt=0; attempt<10; attempt++)); do kill -0 "$pid" 2>/dev/null || break; sleep 1; done
      if [[ "$(server_pid)" == "$pid" ]]; then kill -KILL "$pid" 2>/dev/null || true; fi
    fi
    rm -f "$pid_file"
    if ready; then echo 'Не удалось остановить портал.' >&2; exit 1; fi
    echo 'Портал остановлен.'
    ;;
  status)
    if ready; then echo 'Портал работает.'; else echo 'Портал остановлен.'; fi
    ;;
  address)
    address="${LOCALCHAT_IP:-$(local_address)}"
    if [[ -n "$address" ]]; then printf 'Портал: http://%s:8012\n' "$address"; else echo 'Не удалось определить IP.' >&2; exit 1; fi
    ;;
  *) echo 'Использование: portal.sh {start|stop|status|address}' >&2; exit 2 ;;
esac
