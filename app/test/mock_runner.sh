#!/system/bin/sh
# Emulator-only stand-in for runner.sh: same cmd/output.log protocol, canned link.sh answers,
# so the app UI can be exercised on an AVD without a Retroid. Run: adb shell sh /data/local/tmp/mock_runner.sh
BASE=/sdcard/retroidRootRunner
mkdir -p "$BASE"; echo $$ > "$BASE/runner.pid"; rm -f "$BASE/cmd" "$BASE/stop"
while [ ! -f "$BASE/stop" ]; do
  if [ -f "$BASE/cmd" ]; then
    mv "$BASE/cmd" "$BASE/cmd.run"
    { echo "=== $(date) ==="; cat "$BASE/cmd.run"; echo "--- output ---"; } >> "$BASE/output.log"
    c=$(cat "$BASE/cmd.run")
    case "$c" in
      *"link.sh info"*) printf 'ENV|selinux|Permissive\nENV|sd|/mnt/media_rw/DBB4-D2A0\nENV|sd_free_mb|378000\nENV|int_free_mb|17500\n' ;;
      *"link.sh list"*) printf 'Android/data/com.pes2017.recomp  [ext4-image]  [MOUNTED]\nRoms  [plain]  [MOUNTED]\nAndroid/obb/com.megabonk.nativeport.splittest  [ext4-image]  [not mounted]\nprivate/com.demo.bigquest  [ext4-image]  [MOUNTED]\n' ;;
      *"link.sh sizes"*) printf 'SIZE|Android/data/dev.eden.eden_emulator|340000|0\nSIZE|Android/obb/com.megabonk.nativeport.splittest|365000|0\nSIZE|Android/data/com.android.chrome|2200000|0\nSIZE|Android/data/com.google.android.gms|90000|0\nSIZE|Android/data/org.ppsspp.ppssppgold|5400000|0\nSIZE|Android/data/com.pes2017.recomp|6800000|1\nSIZE|private/app.gamenative|6206111|0\nSIZE|private/com.demo.bigquest|900000|0\nSIZE|private/com.caprado.romgi|457484|0\n' ;;
      *"link.sh verify"*) printf 'OK   Android/data/com.pes2017.recomp\nOK   Roms\nFAIL Android/obb/com.megabonk.nativeport.splittest: not mounted (tap entrypoint.sh or run Re-apply)\nverify: 2 ok, 1 failed\n' ;;
      *"link.sh add"*) for i in 1 2 3 4; do echo "[link] copying... step $i/4"; sleep 1; done; echo "[link] done" ;;
      *"storage.sh volumes"*) printf 'VOL|private|c93b0292-02c9-4305-8292-2015aa80c900|mounted|31182828|24400840\nVOL|public|7FFF-D4DE|mounted|31195136|31194048\nDISK|disk:179,8|62402560\n' ;;
      *"storage.sh apps"*) printf 'APP|org.fdroid.fdroid|internal|40000\nAPP|com.tt2kgames.Borderlands2|c93b0292-02c9-4305-8292-2015aa80c900|5485670\nAPP|dev.eden.eden_emulator|internal|340000\n' ;;
      *"storage.sh"*) for i in 1 2 3; do echo "[storage] working... $i/3"; sleep 1; done; echo "OK   done" ;;
      *"link.sh"*) echo "[link] ok"; sleep 1 ;;
      *) echo pong ;;
    esac >> "$BASE/output.log" 2>&1
    echo "=== exit 0 ===" >> "$BASE/output.log"; rm -f "$BASE/cmd.run"
  fi
  sleep 1
done
rm -f "$BASE/stop" "$BASE/runner.pid"
