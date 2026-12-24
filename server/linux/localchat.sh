#!/usr/bin/env bash
set -euo pipefail
root="${LOCALCHAT_HOME:-$HOME/.local/share/localchat}"
matrix_pid="$root/matrix.pid"
web_pid="$root/web.pid"

owned() {
  local pid name=tuwunel
  [[ "$1" == "$web_pid" ]] && name=localchat-web
  [[ -f "$1" ]] || return 1
  pid="$(cat "$1")"
  [[ "$pid" =~ ^[1-9][0-9]+$ && "/proc/$pid/exe" -ef "$root/bin/$name" ]]
}
ip_address() {
  local address
  address="$(hostname -I 2>/dev/null | awk '{print $1}')" || true
  if [[ -z "$address" ]]; then address="$(ip -o -4 addr show up 2>/dev/null | awk '$2 != "lo" {split($4,a,"/"); print a[1]; exit}')" || true; fi
  printf '%s' "$address"
}

case "${1:-}" in
  start)
    mkdir -p "$root/logs"
    if ! owned "$matrix_pid"; then
      nohup "$root/bin/tuwunel" -c "$root/tuwunel.toml" > "$root/logs/server.log" 2>&1 &
      echo $! > "$matrix_pid"
    fi
    if ! owned "$web_pid"; then
      nohup "$root/bin/localchat-web" > "$root/logs/web.log" 2>&1 &
      echo $! > "$web_pid"
    fi
    sleep 2
    kill -0 "$(cat "$matrix_pid")" 2>/dev/null || { tail -n 30 "$root/logs/server.log" >&2; exit 1; }
    kill -0 "$(cat "$web_pid")" 2>/dev/null || { tail -n 30 "$root/logs/web.log" >&2; exit 1; }
    "$0" address
    ;;
  stop)
    for file in "$web_pid" "$matrix_pid"; do
      if owned "$file"; then
        kill "$(cat "$file")" 2>/dev/null || true
        for ((i=0;i<30;i++)); do owned "$file" || break; sleep 1; done
        if owned "$file"; then echo "Не удалось остановить $file" >&2; exit 1; fi
      fi
      rm -f "$file"
    done
    echo 'LocalChat остановлен.'
    ;;
  status)
    for file in "$matrix_pid" "$web_pid"; do
      if owned "$file"; then echo "Работает: $(basename "$file" .pid)"; else echo "Остановлен: $(basename "$file" .pid)"; fi
    done
    ;;
  address)
    address="$(ip_address)"
    if [[ -z "$address" ]]; then echo 'IP не найден. Укажите локальный IP Linux-устройства вручную.' >&2; exit 1; fi
    printf 'Чат: http://%s:8009\n' "$address"
    ;;
  *) echo 'Использование: localchat.sh {start|stop|status|address}' >&2; exit 2 ;;
esac
