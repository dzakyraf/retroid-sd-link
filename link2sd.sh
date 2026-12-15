#!/bin/bash
# link2sd.sh - host-side front-end for device_files/link.sh.
# Forwards a link.sh subcommand to the on-device root runner and prints its output.
#
#   ./link2sd.sh add Roms          # offload /sdcard/Roms to the SD card
#   ./link2sd.sh list              # show configured links
#   ./link2sd.sh remove Roms
#   ./link2sd.sh selftest
#
# Requires the runner to be live (tap Settings -> Advanced -> Run script as Root
# -> entrypoint.sh once per boot). Uses retroidRootRunner.sh as the transport.
set -euo pipefail
cd "$(dirname "$0")"
[ $# -ge 1 ] || { echo "usage: $0 {add|remove|restore|apply|list|status|selftest} [relpath]"; exit 1; }
# A real 'add' copies GBs to exfat and takes minutes; don't let the poll loop time out.
export RRUN_TIMEOUT="${RRUN_TIMEOUT:-21600}"
# Quote each arg so folder names with spaces survive to the device shell.
exec bash retroidRootRunner.sh "sh /sdcard/retroidRootRunner/link.sh $(printf '%q ' "$@")"
