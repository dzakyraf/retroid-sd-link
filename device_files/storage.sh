#!/system/bin/sh
# storage.sh - adoptable-storage manager (SD card split into an app partition + a normal one).
# Run as root through the runner. Unlike link.sh this needs no boot tap: Android mounts the
# private (adopted) volume itself on every boot.
#
#   storage.sh volumes                   VOL|private|public|<uuid>|<state>|<size_kb>|<free_kb>  and DISK|<id>|<size_kb>
#   storage.sh apps                      APP|<pkg>|<internal|uuid>|<kb>[|fixed]   (user apps, code size; fixed = cannot be moved)
#   storage.sh partition <public_pct>    WIPES the SD card: <pct>% normal (10-90), the rest for apps
#   storage.sh move <pkg> <internal|uuid>
#   storage.sh install <internal|uuid> <file.apk>...   one file, or several splits of one app

set -u
SELF_PKG=com.dzakyraf.retroid_sd_link

die() { echo "FAIL $*"; exit 1; }
nice() { [ "$1" = internal ] && echo "internal storage" || echo "the SD card"; }
ok_target() { case "$1" in internal) return 0 ;; *) echo "$1" | grep -Eq '^[0-9a-f-]{36}$' ;; esac; }

cmd_volumes() {
  sm list-volumes all 2>/dev/null | while read -r id state uuid; do
    case "$id" in
      private:*) dir=/mnt/expand/$uuid; kind=private ;;
      public:*) dir=/storage/$uuid; kind=public ;;
      *) continue ;;
    esac
    [ "$uuid" = null ] && continue
    set -- $(df -k "$dir" 2>/dev/null | awk 'NR==2{print $2, $4}')
    echo "VOL|$kind|$uuid|$state|${1:-0}|${2:-0}"
  done
  for d in $(sm list-disks adoptable 2>/dev/null | sed -n 's/^disk:\(.*\)/\1/p'); do
    major=${d%,*}; minor=${d#*,}
    echo "DISK|disk:$d|$(awk -v a="$major" -v b="$minor" '$1==a && $2==b {print $3}' /proc/partitions)"
  done
}

# Play Store "incremental" installs live on incfs (magic 0x5346434e49); pm move-package refuses them with -6.
is_incfs() { [ "$(stat -f -c %t "$1" 2>/dev/null)" = 5346434e49 ]; }

cmd_apps() {
  pm list packages -f -3 2>/dev/null | sed 's/^package://' | while IFS= read -r line; do
    apk=${line%=*}; pkg=${line##*=}
    [ "$pkg" = "$SELF_PKG" ] && continue
    case "$apk" in
      /mnt/expand/*) loc=$(echo "$apk" | cut -d/ -f4) ;;
      *) loc=internal ;;
    esac
    echo "APP|$pkg|$loc|$(du -sk "${apk%/*}" 2>/dev/null | cut -f1)$(is_incfs "${apk%/*}" && echo '|fixed')"
  done
}

cmd_partition() {
  pct=${1:-}
  case "$pct" in ''|*[!0-9]*) die "usage: partition <10-90>" ;; esac
  [ "$pct" -ge 10 ] && [ "$pct" -le 90 ] || die "ratio must be 10-90"
  disk=$(sm list-disks adoptable 2>/dev/null | head -n 1)
  [ -n "$disk" ] || die "no SD card found"
  # Wiping the card would orphan every app on it.
  cmd_apps | grep -v '|internal|' | grep -q . && die "move all apps back to internal storage first"
  # A mounted link image keeps the card busy: the unmount fails and the split is left half done.
  grep -q . /sdcard/retroid-sd-link/links.conf 2>/dev/null && die "restore your linked folders to internal storage first (More > Moved data > Restore to internal)"
  # After a failed split vold forgets the card but the kernel keeps it mounted, which blocks the next split.
  sm list-volumes all 2>/dev/null | grep '^public:' | grep -qv ' mounted' && for m in /mnt/media_rw/*; do umount -l "$m" 2>/dev/null; done
  echo "partitioning $disk: $pct% normal, rest for apps (the card is erased)"
  sm set-force-adoptable true
  sm partition "$disk" mixed "$pct" || die "sm partition failed"
  i=0
  while [ $i -lt 30 ]; do
    cmd_volumes | grep -q '^VOL|private|' && cmd_volumes | grep -q '^VOL|public|' && { echo "OK   SD card ready"; cmd_volumes; return 0; }
    sleep 1; i=$((i+1))
  done
  die "volumes did not mount; check 'sm list-volumes all'"
}

cmd_move() {
  pkg=${1:-}; target=${2:-}
  echo "$pkg" | grep -Eq '^[A-Za-z0-9._]+$' || die "bad package name"
  ok_target "$target" || die "bad target"
  [ "$pkg" = "$SELF_PKG" ] && die "this app cannot move itself"
  apk=$(pm path "$pkg" 2>/dev/null | head -1 | sed 's/^package://')
  [ "$target" != internal ] && [ -n "$apk" ] && is_incfs "${apk%/*}" && die "$pkg was installed in a way Android cannot move (Play Store style). Reinstall it from an APK file to put it on the SD card."
  am force-stop "$pkg"
  echo "moving $pkg to $(nice "$target") (large apps take many minutes, keep the screen on)"
  # pm move-package prints nothing while it copies, so compare what has arrived at the destination with
  # the size of the code + data being moved and print PROGRESS|<done kb>|<total kb> for the app's bar.
  codedir=${apk%/*}; datadir=/data/user/0/$pkg
  total=$(du -sk "$codedir" "$datadir" 2>/dev/null | awk '{t+=$1} END{print t+0}'); [ "$total" -gt 0 ] || total=1
  if [ "$target" = internal ]; then dest="/data/app/*/$pkg-* /data/user/0/$pkg"
  else dest="/mnt/expand/$target/app/*/$pkg-* /mnt/expand/$target/user/0/$pkg"; fi
  res=/data/local/tmp/move.$$
  rm -f "$res"; ( pm move-package "$pkg" "$target" > "$res" 2>&1; echo done >> "$res" ) &
  while ! grep -q '^done$' "$res" 2>/dev/null; do
    d=$(du -sk $dest 2>/dev/null | awk '{t+=$1} END{print t+0}'); [ "$d" -le "$total" ] || d=$total
    echo "PROGRESS|$d|$total"
    sleep 3
  done
  out=$(grep -v '^done$' "$res"); rm -f "$res"
  case "$out" in
    Success*) echo "OK   $pkg is now on $(nice "$target")" ;;
    *"-6"*) die "$pkg cannot be moved (Android refuses this install layout)" ;;
    *) die "$out" ;;
  esac
}

cmd_install() {
  target=${1:-}; shift
  ok_target "$target" || die "bad target"
  [ $# -ge 1 ] || die "no files"
  for f in "$@"; do
    case "$f" in /*.apk) ;; *) die "not an .apk path: $f" ;; esac
    [ -f "$f" ] || die "missing file: $f"
  done
  opt=
  [ "$target" = internal ] || opt="--force-uuid $target"
  echo "installing $# file(s) on $(nice "$target")"
  # system_server cannot read /sdcard (fuse) paths itself, so every file is streamed in through stdin.
  out=$(pm install-create -r $opt 2>&1)
  sid=$(echo "$out" | sed -n 's/.*\[\([0-9]*\)\].*/\1/p')
  [ -n "$sid" ] || die "could not start install: $out"
  n=0
  for f in "$@"; do
    n=$((n+1))
    out=$(pm install-write -S "$(stat -c %s "$f")" "$sid" "f$n.apk" - < "$f" 2>&1)
    case "$out" in Success*) ;; *) pm install-abandon "$sid" >/dev/null 2>&1; die "$out" ;; esac
  done
  out=$(pm install-commit "$sid" 2>&1)
  case "$out" in
    Success*) echo "OK   installed on $(nice "$target")" ;;
    *) die "$out" ;;
  esac
}

case "${1:-}" in
  volumes) cmd_volumes ;;
  apps) cmd_apps ;;
  partition) shift; cmd_partition "$@" ;;
  move) shift; cmd_move "$@" ;;
  install) shift; cmd_install "$@" ;;
  *) echo "usage: storage.sh {volumes|apps|partition|move|install}"; exit 1 ;;
esac
