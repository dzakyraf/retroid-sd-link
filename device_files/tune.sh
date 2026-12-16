# tune.sh - battery and performance switches the app's "Battery" tab drives (run as root by the helper).
#   status | set <doze|wifi_wakeup|wifi_prompt> <0|1> | bgstate | bg <pkg> <block|allow> | compile <pkg> | apply
BASE=/sdcard/retroid-sd-link
die() { echo "FAIL $*"; exit 1; }
pkgok() { case "$1" in ''|*[!A-Za-z0-9._]*) die "bad package name" ;; esac; }
case "${1:-}" in
  status)
    echo "T|doze|$(cmd deviceidle enabled deep)"
    echo "T|wifi_wakeup|$(settings get global wifi_wakeup_enabled)"
    echo "T|wifi_prompt|$(settings get global wifi_networks_available_notification_on)" ;;
  set)
    case "${3:-}" in 0|1) ;; *) die "value must be 0 or 1" ;; esac
    case "$2" in
      doze) if [ "$3" = 1 ]; then cmd deviceidle enable all; else cmd deviceidle disable all; fi ;;
      wifi_wakeup) settings put global wifi_wakeup_enabled "$3" ;;
      wifi_prompt) settings put global wifi_networks_available_notification_on "$3" ;;
      *) die "unknown setting $2" ;;
    esac
    echo "OK $2=$3" ;;
  bgstate)
    for p in $(pm list packages -3 | cut -d: -f2); do
      case "$p" in com.dzakyraf.retroid_sd_link|com.android.*|com.google.android.*) continue ;; esac   # not ours to block
      if cmd appops get "$p" RUN_ANY_IN_BACKGROUND 2>/dev/null | grep -q ': ignore'; then echo "BG|$p|ignore"; else echo "BG|$p|allow"; fi
    done ;;
  bg)
    pkgok "${2:-}"
    case "${3:-}" in
      block) cmd appops set "$2" RUN_ANY_IN_BACKGROUND ignore && echo "OK $2 blocked in the background" ;;
      allow) cmd appops set "$2" RUN_ANY_IN_BACKGROUND allow && echo "OK $2 allowed in the background" ;;
      *) die "use block or allow" ;;
    esac ;;
  compile)
    pkgok "${2:-}"
    echo "optimizing $2 (this can take a minute)..."
    cmd package compile -m speed-profile -f "$2" && echo "OK $2 optimized" ;;
  apply)
    # Doze resets at every boot; put it back if the app asked for it.
    [ "$(grep '^doze=' "$BASE/sleepsaver.conf" 2>/dev/null | tail -1 | cut -d= -f2)" = 1 ] && cmd deviceidle enable all >/dev/null 2>&1
    exit 0 ;;
  *) die "usage: tune.sh status|set|bgstate|bg|compile|apply" ;;
esac
