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
sh /sdcard/retroidRootRunner/link.sh apply >> /sdcard/retroidRootRunner/output.log 2>&1
# Spawn the runner only if the pid in runner.pid is actually runner.sh (a bare /proc/$pid
# test is wrong: runner.pid survives reboot on /sdcard and the number may be reused). setsid
# + </dev/null detach it so it outlives this session. Simple backgrounded command, kept LAST:
pid=$(cat /sdcard/retroidRootRunner/runner.pid 2>/dev/null); if [ -n "$pid" ] && grep -qa runner.sh "/proc/$pid/cmdline" 2>/dev/null; then :; else setsid sh /sdcard/retroidRootRunner/runner.sh < /dev/null > /sdcard/retroidRootRunner/nohup.log 2>&1 & fi
