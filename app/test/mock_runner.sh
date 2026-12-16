#!/system/bin/sh
# Emulator-only stand-in for runner.sh: same cmd/output.log protocol, canned link.sh answers,
# so the app UI can be exercised on an AVD without a Retroid. Run: adb shell sh /data/local/tmp/mock_runner.sh
BASE=/sdcard/retroid-sd-link
mkdir -p "$BASE"; echo $$ > "$BASE/runner.pid"; rm -f "$BASE/cmd" "$BASE/stop"
while [ ! -f "$BASE/stop" ]; do
  if [ -f "$BASE/cmd" ]; then
    mv "$BASE/cmd" "$BASE/cmd.run"
    { echo "=== $(date) ==="; cat "$BASE/cmd.run"; echo "--- output ---"; } >> "$BASE/output.log"
    c=$(cat "$BASE/cmd.run")
    case "$c" in
      *"link.sh info"*) printf 'ENV|selinux|Permissive\nENV|sd|/mnt/media_rw/DBB4-D2A0\nENV|sd_free_mb|378000\nENV|int_free_mb|17500\n' ;;
      *"link.sh list"*) printf 'Android/data/com.demo.dragonrally  [ext4-image]  [MOUNTED]\nAndroid/obb/com.demo.bigquest  [ext4-image]  [MOUNTED]\nRoms  [plain]  [MOUNTED]\n' ;;
      *"link.sh sizes"*) printf 'SIZE|Android/data/com.demo.starforge|5200000|0\nSIZE|Android/obb/com.demo.starforge|3100000|0\nSIZE|Android/data/com.demo.dragonrally|1400000|1\nSIZE|Android/obb/com.demo.bigquest|1800000|1\nSIZE|Android/data/org.demo.psxplayer|4200000|0\nSIZE|Android/data/com.demo.retrocup|650000|0\nSIZE|Android/data/com.demo.skylanders|90000|0\nSIZE|Android/data/com.demo.tinyfarm|45000|0\nSIZE|private/com.demo.tinyfarm|820000|0\n' ;;
      *"link.sh verify"*) printf 'OK   Android/data/com.demo.dragonrally\nOK   Android/obb/com.demo.bigquest\nOK   Roms\nverify: 3 ok, 0 failed\n' ;;
      *"link.sh add"*) echo "[link] copying..."; for i in 0 1 2 3 4 5 6 7 8 9 10; do echo "PROGRESS|$((i*480000))|4800000"; sleep 2; done; echo "[link] done" ;;
      *"storage.sh volumes"*) printf 'VOL|private|c93b0292-02c9-4305-8292-2015aa80c900|mounted|31182828|24400840\nVOL|public|7FFF-D4DE|mounted|31195136|31194048\nDISK|disk:179,8|62402560\n' ;;
      *"storage.sh apps"*) printf 'APP|com.demo.starforge|internal|2400000\nAPP|com.demo.dragonrally|internal|1800000\nAPP|com.demo.pixelquest|c93b0292-02c9-4305-8292-2015aa80c900|950000\nAPP|com.demo.retrocup|internal|620000\nAPP|com.demo.bigquest|internal|410000\nAPP|com.demo.skylanders|internal|300000\nAPP|org.demo.psxplayer|internal|80000\nAPP|com.demo.tinyfarm|internal|120000|fixed\n' ;;
      *"storage.sh"*) for i in 1 2 3; do echo "[storage] working... $i/3"; sleep 1; done; echo "OK   done" ;;
      *"link.sh"*) echo "[link] ok"; sleep 1 ;;
      *) echo pong ;;
    esac >> "$BASE/output.log" 2>&1
    echo "=== exit 0 ===" >> "$BASE/output.log"; rm -f "$BASE/cmd.run"
  fi
  sleep 1
done
rm -f "$BASE/stop" "$BASE/runner.pid"
