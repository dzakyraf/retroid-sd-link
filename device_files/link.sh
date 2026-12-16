#!/system/bin/sh
# link.sh - Link2SD-style folder offloader for Retroid, run as root via pservice.
#
# Moves a folder under internal /sdcard onto the SD card and bind-mounts it back,
# so apps keep seeing /sdcard/<folder> while the bytes live on the SD card.
# exfat SD cards can't hold symlinks, so this uses mount --bind, not ln -s.
#
# Plain folders (/sdcard/Roms, etc.) bind directly from exfat.
# Android/data/<pkg> and Android/obb/<pkg> use a loop-mounted ext4 image on
# the SD card, since exfat can't store per-app Unix ownership and apps get
# EACCES without it.  SELinux must be Permissive (the Retroid default).
#
#   link.sh add <relpath> [mb] migrate /sdcard/<relpath> to SD and bind it (mb = minimum image size)
#   link.sh add private/<pkg>  same for an app's private data (/data/user/0/<pkg>), ext4 image on the SD
#   link.sh remove <relpath>   unbind (data stays on SD; use restore to pull back)
#   link.sh restore <relpath>  unbind and copy the data back to internal storage
#   link.sh apply              re-bind every configured link (run at boot)
#   link.sh list / status      show configured links and whether each is mounted
#   link.sh selftest           prove bind read/write-through on throwaway dirs
#   link.sh verify             check each link is mounted and writes land on the SD
#   link.sh info / sizes       machine-readable status and Android/{data,obb} sizes (for the app)

set -u
BASE=/sdcard/retroid-sd-link
CONF="$BASE/links.conf"
# Older versions kept everything in /sdcard/retroidRootRunner; carry the link list over once.
[ -f "$CONF" ] || { [ -f /sdcard/retroidRootRunner/links.conf ] && cp /sdcard/retroidRootRunner/links.conf "$CONF"; }
INT_ROOT=/data/media/0
LINKDIR=retroidLink
IMGDIR=rl                              # short name: toybox losetup has a 64-byte path limit
PRIVDIR=p                              # images for private/<pkg> links (shorter still, same limit)
SELF_PKG=com.dzakyraf.retroid_sd_link               # never offload the manager app's own private data
IMG_MNT=/data/local/tmp/rl

log() { echo "[link] $*"; }
free_mb() { df -k "$1" 2>/dev/null | awk 'NR==2{print int($4/1024)}'; }
die() { echo "[link] ERROR: $*" >&2; exit 1; }

sd_root() {
  for d in /mnt/media_rw/*; do
    [ -d "$d" ] && { echo "$d"; return 0; }
  done
  return 1
}

tree_sig() {
  n=$(find "$1" -type f 2>/dev/null | wc -l | tr -d ' ')
  b=$(find "$1" -type f -exec stat -c %s {} + 2>/dev/null | awk '{s+=$1} END{print s+0}')
  echo "$n $b"
}

is_bound() { mountpoint -q "$1"; }

needs_image() {
  case "$1" in
    Android/data/*|Android/obb/*|private/*) return 0 ;;
    *) return 1 ;;
  esac
}

is_private() { case "$1" in private/*) return 0 ;; *) return 1 ;; esac; }

pkg_from_rel() { echo "$1" | sed 's|^Android/[^/]*/||; s|^private/||; s|/.*||'; }

# Where the folder lives on internal storage.
int_path() { if is_private "$1"; then echo "/data/user/0/$(pkg_from_rel "$1")"; else echo "$INT_ROOT/$1"; fi; }

bind_one() {
  mkdir -p "$1" "$2" || return 1
  is_bound "$1" && { log "already mounted: $1"; return 0; }
  if [ -n "$(ls -A "$1" 2>/dev/null)" ]; then
    log "SKIP $1: files written since boot - merge them into $2, then re-run apply"
    return 1
  fi
  mount --bind "$2" "$1" || return 1
  is_bound "$1" && log "mounted $1 -> $2"
}

conf_has() { [ -f "$CONF" ] && grep -q "^$1|" "$CONF"; }
conf_add() { conf_has "$1" || echo "$1|$2|$3" >> "$CONF"; }
conf_del() { [ -f "$CONF" ] && { grep -v "^$1|" "$CONF" > "$CONF.tmp"; mv "$CONF.tmp" "$CONF"; }; }

# --- ext4 image helpers ---

img_path() {
  sd=$1; pkg=$(pkg_from_rel "$2")
  if is_private "$2"; then echo "$sd/$PRIVDIR/$pkg.img"; else echo "$sd/$IMGDIR/$pkg.img"; fi
}

# Mount point of the image; private links get their own so they never collide with data/obb of the same app.
img_mount_dir() {
  pkg=$(pkg_from_rel "$1")
  if is_private "$1"; then echo "$IMG_MNT/priv.$pkg"; else echo "$IMG_MNT/$pkg"; fi
}

img_loop_dev() {
  losetup -j "$1" 2>/dev/null | head -1 | cut -d: -f1
}

img_ensure_mounted() {
  img=$1; mnt=$2
  mkdir -p "$mnt"
  if mountpoint -q "$mnt"; then return 0; fi
  e2fsck -p "$img" >/dev/null 2>&1 || true
  loop=$(img_loop_dev "$img")
  if [ -z "$loop" ]; then
    # toybox losetup errors on a 64-byte path ("> 64 bytes") but still attaches the loop device; use that one
    loop=$(losetup -f --show "$img" 2>/dev/null) || loop=$(img_loop_dev "$img")
    [ -n "$loop" ] || die "losetup failed for $img"
  fi
  mount -t ext4 "$loop" "$mnt" || die "mount ext4 failed for $img"
  restorecon -R "$mnt" 2>/dev/null || true
  log "ext4 image mounted: $img -> $mnt (loop=$loop)"
}

img_unmount() {
  img=$1; mnt=$2
  if mountpoint -q "$mnt"; then
    umount "$mnt" || return 1
  fi
  loop=$(img_loop_dev "$img")
  [ -n "$loop" ] && losetup -d "$loop" 2>/dev/null
  return 0
}

img_create() {
  img=$1; size_mb=$2
  mkdir -p "$(dirname "$img")"
  dd if=/dev/zero of="$img" bs=1M count="$size_mb" 2>/dev/null || die "dd failed for $img"
  mke2fs -t ext4 -I 256 -O project,quota -E quotatype=prjquota -F "$img" >/dev/null 2>&1 || die "mke2fs failed"
}

# --- commands ---

# Pre-create the data/obb dir of an installed app that has never been opened, owned like the
# system would (app uid, ext_data_rw=1078 / ext_obb_rw=1079, setgid 2770).
ensure_app_dir() {
  pkg=$(pkg_from_rel "$1")
  uid=$(awk -v p="$pkg" '$1==p{print $2}' /data/system/packages.list 2>/dev/null)
  [ -n "$uid" ] || die "package $pkg is not installed"
  case "$1" in Android/obb/*) gid=1079 ;; *) gid=1078 ;; esac
  d="$INT_ROOT/$1"
  mkdir -p "$d" && chown "$uid:$gid" "$d" && chmod 2770 "$d" || return 1
  restorecon "$d" 2>/dev/null
  log "created $d for a not-yet-opened app"
  return 0
}

# copy_progress <src dir> <dst dir> <cp flags>: copy the contents and print PROGRESS|<done kb>|<total kb> every 2 s
# (the app turns those lines into a progress bar; destination size is read with du while cp runs).
copy_progress() {
  total=$(du -sk "$1" 2>/dev/null | cut -f1); [ "${total:-0}" -gt 0 ] || total=1
  cp $3 "$1/." "$2/" &
  cpid=$!
  while kill -0 $cpid 2>/dev/null; do
    d=$(du -sk "$2" 2>/dev/null | cut -f1); [ "${d:-0}" -le "$total" ] || d=$total
    echo "PROGRESS|${d:-0}|$total"
    sleep 2
  done
  wait $cpid
}

cmd_add() {
  rel=${1#/}; [ -n "$rel" ] || die "usage: add <relpath under /sdcard>"
  sd=$(sd_root) || die "no SD card mounted under /mnt/media_rw"
  INT=$(int_path "$rel")
  min_mb=${2:-0}
  case "$min_mb" in ''|*[!0-9]*) min_mb=0 ;; esac
  if is_private "$rel"; then
    pkg=$(pkg_from_rel "$rel")
    [ "$pkg" != "$SELF_PKG" ] || die "refusing to offload this manager app's own data"
    pm list packages -s 2>/dev/null | grep -qx "package:$pkg" && die "$pkg is a system app: its private data must stay on internal storage"
    [ -d "$INT" ] || die "$pkg has no private data folder (is it installed?)"
  elif [ ! -d "$INT" ]; then
    needs_image "$rel" && ensure_app_dir "$rel" || die "$INT does not exist"
  fi

  if needs_image "$rel"; then
    cmd_add_image "$rel" "$sd" "$min_mb"
  else
    cmd_add_plain "$rel" "$sd"
  fi
}

cmd_add_plain() {
  rel=$1; sd=$2
  INT="$INT_ROOT/$rel"
  SD="$sd/$LINKDIR/$rel"
  is_bound "$INT" && die "$INT is already a link"
  mkdir -p "$INT" "$SD" || die "mkdir failed"

  if [ -n "$(ls -A "$INT" 2>/dev/null)" ]; then
    log "copying $rel to SD..."
    copy_progress "$INT" "$SD" -r || die "copy failed - nothing deleted"
    src=$(tree_sig "$INT"); dst=$(tree_sig "$SD")
    [ "$src" = "$dst" ] || die "verify mismatch (int=$src sd=$dst) - nothing deleted"
    log "verified ($src); clearing internal copy"
    rm -rf "${INT:?}/"* "${INT:?}/".[!.]* 2>/dev/null
  fi

  bind_one "$INT" "$SD" || die "bind failed"
  conf_add "$rel" "$INT" "$SD"
  log "done: /sdcard/$rel now lives on the SD card"
}

cmd_add_image() {
  rel=$1; sd=$2; min_mb=${3:-0}
  pkg=$(pkg_from_rel "$rel")
  INT=$(int_path "$rel")
  img=$(img_path "$sd" "$rel")
  mnt=$(img_mount_dir "$rel")

  is_bound "$INT" && die "$INT is already a link"

  # Force-stop the app so it's not writing during migration
  am force-stop "$pkg" 2>/dev/null || true
  sleep 1

  # Size the image: du of internal data × 1.5, minimum 50 MB
  raw_kb=$(du -s "$INT" 2>/dev/null | awk '{print $1}')
  raw_kb=${raw_kb:-0}
  size_mb=$(( (raw_kb * 3 / 2 / 1024) + 1 ))
  [ "$size_mb" -lt 50 ] && size_mb=50
  [ "$size_mb" -lt "$min_mb" ] && size_mb=$min_mb
  # Cap at available SD space minus 500 MB safety margin
  sd_avail_mb=$(free_mb "$sd")
  if [ -n "$sd_avail_mb" ] && [ "$size_mb" -gt "$((sd_avail_mb - 500))" ]; then
    die "image needs ${size_mb}MB but SD only has ${sd_avail_mb}MB free"
  fi

  log "creating ${size_mb}MB ext4 image for $pkg..."
  img_create "$img" "$size_mb"
  img_ensure_mounted "$img" "$mnt"

  # Copy with -a to preserve ownership (ext4 supports it)
  if [ -n "$(ls -A "$INT" 2>/dev/null)" ]; then
    log "copying $rel to ext4 image..."
    mkdir -p "$mnt/$pkg"
    copy_progress "$INT" "$mnt/$pkg" -a || die "copy failed - nothing deleted"
    src=$(tree_sig "$INT"); dst=$(tree_sig "$mnt/$pkg")
    [ "$src" = "$dst" ] || die "verify mismatch (int=$src img=$dst) - nothing deleted"
    log "verified ($src); clearing internal copy"
    am force-stop "$pkg" 2>/dev/null || true   # the copy can take minutes; make sure the app did not restart
    # Preserve the directory itself as a mountpoint (keep owner/mode)
    owner=$(stat -c '%u:%g' "$INT")
    mode=$(stat -c '%a' "$INT")
    rm -rf "${INT:?}/"* "${INT:?}/".[!.]* 2>/dev/null
    chown "$owner" "$INT" 2>/dev/null
    chmod "$mode" "$INT" 2>/dev/null
  else
    mkdir -p "$mnt/$pkg"
    # Set ownership to match the internal dir
    owner=$(stat -c '%u:%g' "$INT")
    chown "$owner" "$mnt/$pkg" 2>/dev/null
    chmod "$(stat -c '%a' "$INT")" "$mnt/$pkg" 2>/dev/null
  fi

  restorecon -R "$mnt/$pkg" 2>/dev/null || true
  bind_one "$INT" "$mnt/$pkg" || die "bind failed"
  is_private "$rel" && restorecon -R "$INT" 2>/dev/null   # app data needs the app's own SELinux categories
  conf_add "$rel" "$INT" "$img"
  log "done: $rel now lives on an ext4 image on the SD card ($img)"
}

cmd_remove() {
  rel=${1#/}; INT=$(int_path "$rel")
  if is_bound "$INT"; then
    umount "$INT" && log "unbound $INT" || die "umount failed"
  fi
  if needs_image "$rel" && [ -f "$CONF" ]; then
    img=$(grep "^$rel|" "$CONF" | cut -d'|' -f3)
    if [ -n "$img" ]; then
      mnt=$(img_mount_dir "$rel")
      img_unmount "$img" "$mnt" 2>/dev/null
    fi
  fi
  conf_del "$rel"
  log "removed link $rel (data remains on SD)"
}

cmd_restore() {
  rel=${1#/}; sd=$(sd_root) || die "no SD card"

  if needs_image "$rel"; then
    cmd_restore_image "$rel" "$sd"
  else
    cmd_restore_plain "$rel" "$sd"
  fi
}

cmd_restore_plain() {
  rel=$1; sd=$2
  INT="$INT_ROOT/$rel"; SD="$sd/$LINKDIR/$rel"
  is_bound "$INT" && umount "$INT"
  if [ -d "$SD" ]; then
    log "copying $rel back to internal storage..."
    mkdir -p "$INT"; copy_progress "$SD" "$INT" -r || die "restore copy failed - SD copy kept"
    s=$(tree_sig "$SD"); d=$(tree_sig "$INT")
    [ "$s" = "$d" ] || die "restore verify mismatch (sd=$s int=$d) - SD copy kept"
    chown -R media_rw:media_rw "$INT" 2>/dev/null
    restorecon -R "$INT" 2>/dev/null
    log "restored; SD copy left at $SD (delete it yourself when happy)"
  fi
  conf_del "$rel"
}

cmd_restore_image() {
  rel=$1; sd=$2
  pkg=$(pkg_from_rel "$rel")
  INT=$(int_path "$rel")
  img_line=$([ -f "$CONF" ] && grep "^$rel|" "$CONF" || true)
  img=$(echo "$img_line" | cut -d'|' -f3)

  is_bound "$INT" && umount "$INT"

  if [ -n "$img" ] && [ -f "$img" ]; then
    mnt=$(img_mount_dir "$rel")
    img_ensure_mounted "$img" "$mnt"
    if [ -d "$mnt/$pkg" ]; then
      am force-stop "$pkg" 2>/dev/null || true
      log "copying $rel back to internal storage..."
      mkdir -p "$INT"; copy_progress "$mnt/$pkg" "$INT" -a || die "restore copy failed - image kept"
      s=$(tree_sig "$mnt/$pkg"); d=$(tree_sig "$INT")
      [ "$s" = "$d" ] || die "restore verify mismatch (img=$s int=$d) - image kept"
      restorecon -R "$INT" 2>/dev/null
      log "restored; image left at $img (delete it yourself when happy)"
    fi
    img_unmount "$img" "$mnt" 2>/dev/null
  fi
  conf_del "$rel"
}

mark_applied() { settings get global boot_count > "$BASE/applied.boot" 2>/dev/null; }

cmd_apply() {
  [ -f "$CONF" ] || { mark_applied; log "no links configured"; return 0; }
  sd=$(sd_root) || { log "SD card not mounted - skipping (data left untouched)"; return 0; }
  while IFS='|' read -r rel INT SD_OR_IMG; do
    [ -n "$rel" ] || continue
    case "$SD_OR_IMG" in
      *.img)
        pkg=$(pkg_from_rel "$rel")
        img="$SD_OR_IMG"
        # Re-resolve SD root in case volume id changed
        new_sd=$(img_path "$sd" "$rel")
        [ -f "$new_sd" ] && img="$new_sd"
        if [ ! -f "$img" ]; then
          log "skip $rel: image missing ($img)"; continue
        fi
        mnt=$(img_mount_dir "$rel")
        img_ensure_mounted "$img" "$mnt" || { log "skip $rel: mount failed"; continue; }
        if [ ! -d "$mnt/$pkg" ]; then
          log "skip $rel: pkg dir missing in image"; continue
        fi
        bind_one "$INT" "$mnt/$pkg" && is_private "$rel" && restorecon -R "$INT" 2>/dev/null
        ;;
      *)
        SD="$sd/$LINKDIR/$rel"
        if [ ! -d "$SD" ]; then
          log "skip $rel: SD target missing ($SD)"; continue
        fi
        bind_one "$INT" "$SD"
        ;;
    esac
  done < "$CONF"
  mark_applied
}

cmd_list() {
  [ -f "$CONF" ] || { echo "(no links configured)"; return 0; }
  while IFS='|' read -r rel INT SD_OR_IMG; do
    [ -n "$rel" ] || continue
    if is_bound "$INT"; then st="MOUNTED"; else st="not mounted"; fi
    case "$SD_OR_IMG" in
      *.img) mode="[ext4-image]" ;;
      *) mode="[plain]" ;;
    esac
    echo "$rel  $mode  [$st]"
  done < "$CONF"
}

cmd_selftest() {
  sd=$(sd_root) || die "no SD card"
  log "--- plain bind test ---"
  t="$sd/$LINKDIR/.selftest"; m="$INT_ROOT/.selftest"
  rm -rf "$t" "$m"; mkdir -p "$t" "$m"
  echo ok > "$t/probe"
  mount --bind "$t" "$m" || die "plain bind failed"
  [ "$(cat "$m/probe")" = ok ] || die "plain read-through failed"
  echo wb > "$m/wb"; [ "$(cat "$t/wb")" = wb ] || die "plain write-through failed"
  umount "$m"; rm -rf "$t" "$m"
  log "plain bind PASSED"

  log "--- ext4 image test ---"
  timg="$sd/$LINKDIR/.selftest.img"
  tmnt="$IMG_MNT/.selftest"
  rm -f "$timg"
  img_create "$timg" 5
  img_ensure_mounted "$timg" "$tmnt"
  mkdir -p "$tmnt/testdir"
  chown 10000:1078 "$tmnt/testdir" 2>/dev/null
  echo ok > "$tmnt/testdir/probe"
  chown 10000:1078 "$tmnt/testdir/probe" 2>/dev/null
  tgt="$INT_ROOT/.selftest_img"
  mkdir -p "$tgt"
  mount --bind "$tmnt/testdir" "$tgt" || die "image bind failed"
  [ "$(cat "$tgt/probe")" = ok ] || die "image read-through failed"
  echo wb > "$tgt/wb"; [ "$(cat "$tmnt/testdir/wb")" = wb ] || die "image write-through failed"
  own=$(stat -c '%u' "$tmnt/testdir/probe")
  [ "$own" = "10000" ] || die "image ownership not preserved (got $own)"
  umount "$tgt"; rmdir "$tgt"
  img_unmount "$timg" "$tmnt"
  rm -f "$timg"; rmdir "$tmnt" 2>/dev/null
  log "ext4 image PASSED (bind + write-through + ownership preserved)"
  log "selftest PASSED"
}

# Machine-readable lines for the Android app (ENV|key|value, SIZE|rel|kb|linked).
cmd_info() {
  sd=$(sd_root) || sd=""
  echo "ENV|selinux|$(getenforce 2>/dev/null)"
  echo "ENV|sd|${sd:-none}"
  [ -n "$sd" ] && echo "ENV|sd_free_mb|$(free_mb "$sd")"
  echo "ENV|int_free_mb|$(free_mb /data)"
}

cmd_sizes() {
  for d in "$INT_ROOT"/Android/data/* "$INT_ROOT"/Android/obb/*; do
    [ -d "$d" ] || continue
    if is_bound "$d"; then l=1; else l=0; fi
    echo "SIZE|${d#$INT_ROOT/}|$(du -sk "$d" 2>/dev/null | cut -f1)|$l"
  done
  # App-private data of user-installed apps only (never system apps or this manager).
  pm list packages -3 2>/dev/null | sed 's/^package://' | while read -r pkg; do
    [ "$pkg" = "$SELF_PKG" ] && continue
    d=/data/user/0/$pkg
    [ -d "$d" ] || continue
    if is_bound "$d"; then l=1; else l=0; fi
    echo "SIZE|private/$pkg|$(du -sk "$d" 2>/dev/null | cut -f1)|$l"
  done
}

# Check every configured link: bound, backing store present, and a write probe lands in the
# backing store (so the app really writes to the SD, not internal storage).
cmd_verify() {
  ok=0; bad=0
  [ -f "$CONF" ] || { log "no links configured"; return 0; }
  sd=$(sd_root) || die "SD card not mounted"
  while IFS='|' read -r rel INT SD_OR_IMG; do
    [ -n "$rel" ] || continue
    case "$SD_OR_IMG" in
      *.img) pkg=$(pkg_from_rel "$rel"); back="$(img_mount_dir "$rel")/$pkg"; [ -f "$SD_OR_IMG" ] || { echo "FAIL $rel: image missing"; bad=$((bad+1)); continue; } ;;
      *) back="$sd/$LINKDIR/$rel" ;;
    esac
    is_bound "$INT" || { echo "FAIL $rel: not mounted (tap entrypoint.sh or run Re-apply)"; bad=$((bad+1)); continue; }
    [ -d "$back" ] || { echo "FAIL $rel: backing store missing"; bad=$((bad+1)); continue; }
    p=".rl_probe_$$"
    echo ok > "$INT/$p" 2>/dev/null
    if [ "$(cat "$back/$p" 2>/dev/null)" = ok ]; then echo "OK   $rel"; ok=$((ok+1)); else echo "FAIL $rel: write did not reach the SD"; bad=$((bad+1)); fi
    rm -f "$INT/$p" "$back/$p"
  done < "$CONF"
  echo "verify: $ok ok, $bad failed"
  [ "$bad" -eq 0 ]
}

mkdir -p "$BASE"
case "${1:-}" in
  add)     shift; cmd_add "$@";;
  remove)  shift; cmd_remove "$@";;
  restore) shift; cmd_restore "$@";;
  apply)   cmd_apply;;
  list|status) cmd_list;;
  selftest) cmd_selftest;;
  verify)  cmd_verify;;
  info)    cmd_info;;
  sizes)   cmd_sizes;;
  *) echo "usage: link.sh {add|remove|restore|apply|list|status|selftest|verify|info|sizes} [relpath]"; exit 1;;
esac
