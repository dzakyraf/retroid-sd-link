# sleepsaver.sh - while the screen stays off, turn Wi-Fi and Bluetooth off; turn them back on at wake.
# Runs as root (started by entrypoint.sh). Event driven: one blocking logcat read, no polling of the
# screen. Settings live in sleepsaver.conf (written by the app): enabled=0|1, delay=<minutes>,
# bluetooth=0|1, skip_charging=0|1. Off by default.
BASE=/sdcard/retroid-sd-link
CONF=$BASE/sleepsaver.conf
ST=/data/local/tmp/sleepsaver
cfg() { v=$(grep "^$1=" "$CONF" 2>/dev/null | tail -1 | cut -d= -f2); echo "${v:-$2}"; }
now() { cut -d. -f1 /proc/uptime; }   # boottime: keeps counting while the device is suspended
log() { echo "[sleepsaver] $(date +%T) $*" >> "$BASE/output.log"; }

restore() {
  [ -f $ST.did ] || return 0
  d=$(cat $ST.did); rm -f $ST.did
  case "$d" in *w*) svc wifi enable ;; esac
  case "$d" in *b*) cmd bluetooth_manager enable >/dev/null 2>&1 ;; esac
  log "screen on: turned back on [$d]"
}

watch() {
  logcat -b events -T 1 -v threadtime screen_toggled:I '*:S' | while read -r l; do
    case "$l" in
      *"screen_toggled: 0"*) now > $ST.off ;;
      *"screen_toggled: 1"*) rm -f $ST.off; restore ;;
    esac
  done
}

sh "$BASE/tune.sh" apply   # Doze resets at boot
echo $$ > "$BASE/sleepsaver.pid"
rm -f $ST.off $ST.did
( while true; do watch; sleep 5; done ) &
log "started pid $$"
# This loop only runs while the CPU is awake anyway; suspend freezes it for free.
while true; do
  sleep 20
  if [ "$(cfg enabled 0)" != 1 ]; then restore; continue; fi
  [ -f $ST.off ] && [ ! -f $ST.did ] || continue
  [ $(( $(now) - $(cat $ST.off) )) -ge $(( $(cfg delay 10) * 60 )) ] || continue
  if [ "$(cfg skip_charging 1)" = 1 ] && dumpsys battery | grep -qE "(AC|USB|Wireless) powered: true"; then continue; fi
  dumpsys audio | grep AudioPlaybackConfiguration | grep -q "state:started" && continue   # something is playing
  d=""
  [ "$(settings get global wifi_on)" != 0 ] && svc wifi disable && d=w
  [ "$(cfg bluetooth 1)" = 1 ] && [ "$(settings get global bluetooth_on)" = 1 ] && cmd bluetooth_manager disable >/dev/null 2>&1 && d="${d}b"
  echo "$d" > $ST.did
  log "screen off for $(cfg delay 10) min: turned off [$d]"
done
