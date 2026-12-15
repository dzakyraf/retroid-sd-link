# boot.sh - the lightweight per-boot tap: re-apply SD links and exit.
# Runs link.sh apply directly as root (pservice), leaves NO background process, so the
# "Run script as Root" dialog closes on its own and no root daemon lingers afterwards.
# Use entrypoint.sh instead when you also want the runner up for PC-driven setup.
sh /sdcard/retroidRootRunner/link.sh apply >> /sdcard/retroidRootRunner/output.log 2>&1
