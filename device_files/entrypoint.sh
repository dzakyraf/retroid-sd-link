# Full setup tap: re-apply SD links AND bring the runner up (for PC-driven link2sd/root
# commands). For the daily boot tap that just restores links, use boot.sh instead - it
# leaves nothing running and its dialog closes cleanly.
#
# pservice runs this file ONE LINE AT A TIME, each line a separate root shell with NO shared
# state, and it waits for each line's output pipe to close. So every line is self-contained
# (absolute paths, no vars across lines, no multi-line if/while), and a backgrounded command
# must be a SIMPLE command with its own </dev/null >file 2>&1 (not a `{ } &` or `a || b &`
# compound: that spawns a subshell which keeps pservice's pipe open and hangs the dialog).
# Re-apply SD links for this boot (synchronous, runs directly as root):
sh /sdcard/retroid-sd-link/link.sh apply >> /sdcard/retroid-sd-link/output.log 2>&1
# Battery saver (Wi-Fi/Bluetooth off while asleep): idle unless enabled in the app. Same pid check as the runner.
pid=$(cat /sdcard/retroid-sd-link/sleepsaver.pid 2>/dev/null); if [ -n "$pid" ] && grep -qa sleepsaver.sh "/proc/$pid/cmdline" 2>/dev/null; then :; else setsid sh /sdcard/retroid-sd-link/sleepsaver.sh < /dev/null > /dev/null 2>&1 & fi
# Spawn the runner only if the pid in runner.pid is actually runner.sh (a bare /proc/$pid
# test is wrong: runner.pid survives reboot on /sdcard and the number may be reused). setsid
# + </dev/null detach it so it outlives this session. Simple backgrounded command, kept LAST:
pid=$(cat /sdcard/retroid-sd-link/runner.pid 2>/dev/null); if [ -n "$pid" ] && grep -qa runner.sh "/proc/$pid/cmdline" 2>/dev/null; then :; else setsid sh /sdcard/retroid-sd-link/runner.sh < /dev/null > /sdcard/retroid-sd-link/nohup.log 2>&1 & fi
