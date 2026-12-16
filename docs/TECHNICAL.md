# Technical notes

Details for anyone who wants to run the scripts by hand, extend them, or understand why the
approach works. For the short version see the [README](../README.md).

- [Runner setup and usage](#prerequisites)
- [Link2SD CLI, modes and limits](#link2sd-offload-internal-folders-to-the-sd-card)
- [Retroid SD Link app internals](#retroid-sd-link-on-device-app)
- [Boot behaviour](#running-links-at-boot-one-tap-no-true-persistence)
- [Research and findings](#how-it-works-research-and-findings)

## Prerequisites

- Retroid device with **USB (or wireless) debugging enabled**
- `adb` installed on your computer, device connected and authorized
- A Retroid device with **"Run script as root"** developer feature available
  - Supported on most if not all Retroid devices (testing done with Retroid Pocket 5)

## Initial Setup

From the root of this repository:

```bash
adb shell "mkdir -p /sdcard/retroid-sd-link" # Create a folder for application files
adb push device_files/*.sh /sdcard/retroid-sd-link/ # Push the scripts to the device
adb shell "chmod 755 /sdcard/retroid-sd-link/*.sh" # Set execute permissions
```

## Usage

### 1. Spawn the runner via the entrypoint

- Navigate to **Settings** ➡️ **Handheld Settings** ➡️ **Advanced** ➡️ **Run script as Root**
- Browse to `/sdcard/retroid-sd-link/` and select `entrypoint.sh`

### 2. Send commands

Helper script `retroidRootRunner.sh` sends commands, then polls `output.log` for a
completion marker, and ultimately returns both to your shell (with error handling).

For Example:

```bash
./retroidRootRunner.sh 'id; getenforce'
```

Output:

```text
=== Mon Aug 17 21:58:15 EDT 2026 ===
id; getenforce
--- output ---
uid=0(root) gid=0(root) groups=0(root) context=u:r:pservice:s0
Permissive
=== exit 0 ===
```

Tune polling if needed: `RRUN_POLL_INTERVAL` (default 1s), `RRUN_TIMEOUT`
(default 60s). See `./retroidRootRunner.sh --help` for details.

### 3. Kill / shut down

```bash
./retroidRootRunner.sh kill
```

Output:

```text
Stopping runner...
Stopped and cleaned up.
```

Touches `stop`, waits for the runner to log its exit, then removes the
leftover `cmd`/`stop`/`runner.pid` control files.

## Link2SD: offload internal folders to the SD card

`device_files/link.sh` + the `link2sd.sh` host wrapper move a folder that lives under
internal `/sdcard` onto the SD card and **bind-mount it back**, so apps keep seeing
`/sdcard/<folder>` while the bytes live on the card. SD cards are usually **exfat**, which
can't hold symlinks, so this uses `mount --bind` rather than `ln -s` (classic Link2SD needed
an ext4 second partition; this doesn't).

```bash
./link2sd.sh add Roms                           # offload /sdcard/Roms (plain bind)
./link2sd.sh add Android/data/com.example.game  # offload app data (ext4 image)
./link2sd.sh list                               # show configured links
./link2sd.sh restore Roms                       # copy back to internal and unbind
./link2sd.sh remove Roms                        # just unbind (data stays on card)
./link2sd.sh selftest                           # prove both modes work
```

`add` copies the folder, **verifies file count and total bytes against a fresh scan before
deleting the internal copy**, then binds. Setting up a link needs the runner live (tap
`entrypoint.sh` — see Usage); close the app that owns the folder first.

**Two modes (auto-selected by path):**

- **Plain mode** — for regular `/sdcard` folders (`Roms`, `RetroArch`, `Downloads`, etc.).
  Copies to `<SD>/retroidLink/<folder>` and binds directly from exfat.
- **ext4-image mode** — for `Android/data/<pkg>` and `Android/obb/<pkg>`. Creates a
  loop-mounted ext4 image file on the SD card (`<SD>/rl/<pkg>.img`), copies data with
  preserved Unix ownership (which exfat can't store), and binds the image back. The image
  is sized at 1.5× the data plus headroom (minimum 50 MB). Runs `e2fsck -p` on each boot
  apply to recover from unclean shutdowns.

**Limits (read before using):**

- **exfat filename rules.** exfat is case-insensitive and forbids `: ? * " < > | \`. A folder
  whose name collides on case, or contains those characters, makes the copy fail — `add`
  aborts safely without deleting anything, but it won't link.
- **`restore` leaves the SD copy behind.** Re-adding the same folder then aborts with "verify
  mismatch" if the two differ — a safe abort; delete the SD copy first to re-add.
- **Tap the boot script before opening games**, not after. See the boot section below for why.
  This is especially important for ext4-image links: a game launched before `boot.sh` may
  re-download GBs into the 11 GB of free internal space.
- **SELinux must be Permissive** (the Retroid default). The ext4 image mode triggers SELinux
  audit denials on the loop device that are allowed only in permissive mode. Don't flip the
  "Force SeLinux" toggle in Handheld Settings if you use image links.

### Retroid SD Link: on-device app

`app/` builds **Retroid SD Link**, an Android app that drives the same `link.sh` through the root
runner (it writes the `cmd` file and reads `output.log`, like `retroidRootRunner.sh` does).

```bash
app/build.sh                                    # javac + aapt2 + d8, no Gradle; needs the Android SDK
adb install -r app/build/RetroidSDLink.apk
adb shell appops set com.dzakyraf.retroid_sd_link MANAGE_EXTERNAL_STORAGE allow   # or use the Guide tab's button
```

- **Links**: every link with its mount state; Verify all, Re-apply, Self-test, Restore, Unlink.
- **Offload a game**: scans `Android/data` and `Android/obb`, lists folders by size with app
  names; tap one to move it to the SD card.
- **Guide**: live checklist (file access, scripts, runner, SD, SELinux, links) and the
  every-boot steps, with buttons to open Handheld Settings and stop the runner.

UI: dark card layout with a left navigation rail, status chips, app icons and size bars; it
adapts between the Retroid's landscape screen and portrait. To work on it without a Retroid,
start an emulator and run the canned-answer stand-in for the runner:

```bash
adb install -r app/build/RetroidSDLink.apk
adb push app/test/mock_runner.sh /data/local/tmp/
adb shell appops set com.dzakyraf.retroid_sd_link MANAGE_EXTERNAL_STORAGE allow
adb shell 'nohup sh /data/local/tmp/mock_runner.sh >/dev/null 2>&1 &'
```

The app installs the bundled scripts into `/sdcard/retroid-sd-link` itself. It cannot gain
root on its own: the runner must be up (tap `entrypoint.sh` once per boot), and long
operations can't be cancelled from the app. `link.sh verify|info|sizes` are the machine
interfaces it uses.

### Folder picker, never-opened apps, boot reminder

- `link.sh add <relpath> [mb]`: for `Android/data|obb/<pkg>` that does not exist yet, `ensure_app_dir` creates it
  (owner from `/data/system/packages.list`, group `ext_data_rw`/`ext_obb_rw`, mode 2770) before the image is made.
  `mb` is the minimum image size, since a fresh game's final size is unknown (app offers 5/10/20/40 GB).
  The gid/mode values are untested on a real RP6.
- Folder picker: browses `/storage/emulated/0` (hides `Android`), rejects `' : ? * " < > | \` and overlaps with existing links.
- Reminder: `link.sh apply`/`boot.sh` write `applied.boot` (= `settings get global boot_count`). The app's
  `BOOT_COMPLETED` receiver posts a notification when `links.conf` has entries and the marker doesn't match the
  current boot; a 15-minute persisted job (and opening the app) clears it once they match. Tested on the emulator
  with `adb root` + `am broadcast`; not on the RP6.

### App-private data mode (`private/<pkg>`)

`link.sh add private/<pkg>` moves `/data/user/0/<pkg>` into an ext4 image at `<SD>/p/<pkg>.img` (the `p`
folder keeps the path under losetup's 64-byte limit) and binds it back. The image is mounted at
`/data/local/tmp/rl/priv.<pkg>`, so it never collides with the `Android/data` or `obb` image of the same app.
After the bind it runs `restorecon -R` on the app dir so it keeps the app's own SELinux categories.

- Refused: this manager app, system apps (`pm list packages -s`) and packages that aren't installed.
- `sizes` lists private data for user-installed apps (`pm list packages -3`) as `SIZE|private/<pkg>|kb|linked`.
- Verified on a Retroid Pocket 6 with Megabonk: add, verify, the app wrote its save into the image,
  simulated reboot (unmount everything, then `apply`), and `restore`. The app process sees the mount at both
  `/data/user/0/<pkg>` and `/data/data/<pkg>` with no restart needed.
- Not verified: a real reboot, multi-GB data, GameNative's Wine workload, or apps that start before `apply`
  (they would see an empty folder, and `apply` skips a non-empty folder rather than overwrite it).
- Why the installed APK can't be moved: `/data/app` is read by the package manager at boot, before the
  root script can run, so a late mount would leave the package looking missing.

### App layout

Tabs: **Home** (next step, storage meters, goals), **Games** (user apps by internal use, one choice dialog per
game: move whole game via `pm move-package`, or move only its `Android/data|obb` through `link.sh`),
**Install** (APK list, then a storage choice), **SD card** (two ways to use the card; partitioning), **More**
(the original Moved data / Pick a folder / Setup help pages). Wording avoids terms like mount, link and
partition on the first screens on purpose.

### Battery & Perf

- `device_files/tune.sh` (status, set, bgstate, bg, compile, apply) backs the Battery tab: Doze via `cmd deviceidle`,
  the two Wi-Fi settings via `settings put global`, per-app background blocking via `cmd appops ... RUN_ANY_IN_BACKGROUND`,
  and `cmd package compile -m speed-profile`. `apply` re-enables Doze from `sleepsaver.conf` after a boot.
- `device_files/sleepsaver.sh` waits on the `screen_toggled` event-log line (one blocking `logcat -b events`). A 20 s tick
  compares `/proc/uptime` (boottime, so it keeps counting in suspend) with the screen-off time and then runs
  `svc wifi disable` / `cmd bluetooth_manager disable`, remembering what it turned off so wake restores only that.
  `entrypoint.sh` starts it with the same pid check as the runner; its settings are `sleepsaver.conf`, written by the app.

### Apps on the SD card (adoptable storage)

The Games, Install and SD card tabs drive `device_files/storage.sh` through the same runner. It uses Android's own adoptable
storage instead of link images: `sm partition <disk> mixed <public%>` splits the card into a normal exfat part
(ratio is the public share, 10-90) and an encrypted private part Android mounts at `/mnt/expand/<uuid>`.
Installed apps move with `pm move-package <pkg> <uuid|internal>`; APKs install with
`pm install -r --force-uuid <uuid>` (`install-multiple` for several files).

- Unlike links, nothing needs re-applying after a reboot: Android mounts the private volume itself.
- Partitioning erases the card, and `storage.sh` refuses while any app still lives on the private volume.
- The private part is encrypted and bound to this device; pulling the card breaks the apps on it.
- Verified on a Retroid Pocket 6 (Android 13): partition, `move-package` both ways, and a 5.2 GB game
  (about 12 minutes at SD speed) that then launched. Some apps refuse (`-6`, "Move only supported for modern
  cluster style installs"); the script reports that and nothing changes.
- The installer lists single `.apk` files from Download, Downloads and the storage roots; bundles (`.xapk`,
  `.apks`) are not handled. An already-installed app is updated in place, on the storage it already uses.
- Partitioning unmounts `/sdcard`, and Android kills every process with files open there, **including the runner**.
  The app therefore never sees an exit marker: it uses a short timeout, tells the user the helper stopped, and the
  split is confirmed once the runner is started again (verified: both volumes mount and the SD card tab shows them).
- Reformatting a card that held an adopted volume needed a reboot: the old `private:` dm-crypt device stayed
  mapped (held open) so the kernel kept the stale partition table and `sm partition ... public` hung.
- APKs must be streamed into the installer (`pm install-create` / `install-write ... - < file` / `install-commit`).
  `pm install /sdcard/...` fails because system_server cannot read the fuse path (avc denial). Verified: Link2SD-Plus
  installed from Download straight onto the private volume (`/mnt/expand/<uuid>/app/...`) via the Install tab.

### Running links at boot (one tap, no true persistence)

On this firmware the "Run script as Root" screen is a **non-exported** Activity with **no boot
hook**, so nothing can auto-run a root script at boot without actually rooting. The practical
setup is one manual tap per boot:

**Settings → Handheld Settings → Advanced → Run script as Root → `boot.sh`**

Two scripts, pick per tap:

- **`boot.sh` — the daily boot tap.** Runs `link.sh apply` (re-binds every configured link) and
  exits, leaving **no root daemon running**. Prefer it for daily use: while the runner lives,
  anything that can write `cmd` gets root. This is all you need once your links are set up.
- **`entrypoint.sh` — the setup tap.** Also re-applies links, then starts the **runner** so you
  can drive `link2sd.sh` / root commands from your PC. Use it only when adding/removing links or
  sending ad-hoc root commands; the runner is `setsid`-detached and keeps running afterwards.

Both close the "Run script" dialog on their own.

A launcher shortcut gets you one hop away: `com.rp.settings`'s `MainSettingsActivity` is
exported, so `adb shell am start -n com.rp.settings/com.ro.settings.activity.MainSettingsActivity`
(or a homescreen Activity shortcut to it) opens Handheld Settings directly — you still tap
through to Run script as Root. A fully automatic "tap it for me" is possible as an `am start` +
`input tap` host script if you want one.

Things to know about the boot tap:

- **Tap it before launching games.** Between boot and the tap each linked folder is an empty,
  *unbound* internal directory. `apply` **refuses to mount over a non-empty folder**, so if an
  app wrote into one first, that link is skipped (and logged) rather than hiding the new data —
  but then it isn't on the SD card either. Tapping first avoids this. Cocoon/your launcher may
  need a library rescan after the links mount.
- **`apply` skips** when the SD card isn't mounted, so a booted-without-card state can't trigger
  the shadowing trap above.

### How pservice runs the script (if you edit these)

`PServiceBridgeV2` feeds the file to root **one physical line at a time, each in a separate
shell with no shared state, and it waits for each line's output pipe to close.** So every
top-level line must be self-contained (absolute paths, no variables carried between lines, no
multi-line `if`/`while`). A backgrounded command must be a **simple** command with its own
`</dev/null >file 2>&1` (see `entrypoint.sh`'s runner spawn) — a backgrounded `{ … } &` or
`a || b &` compound spawns a subshell that holds pservice's pipe open and hangs the dialog at
100%.

## How it works: research and findings

This section documents the approaches explored to offload internal storage to the SD card
on a stock (unrooted) Retroid Pocket 6 (Snapdragon 8 Gen 2, Android 13, SELinux Permissive).

### Device storage architecture

- **Internal storage** (`/data`, f2fs, 101 GB): `/data/media/0` is the backing store of
  `/sdcard`, served to apps via FUSE at `/storage/emulated/0`.
- **SD card** (`/mnt/media_rw/DBB4-D2A0`, exfat, 477 GB): mounted with
  `uid=1023,gid=1023,fmask=0007,dmask=0007` — all files appear as `media_rw:media_rw` mode
  `0770`. exfat **cannot store Unix ownership, permissions, or symlinks**.
- **`Android/data` and `Android/obb`** bypass FUSE entirely — they are **direct f2fs bind
  mounts** from `/dev/block/dm-14`, visible in 8 mount points across different namespaces.
  Each app's subdirectory is owned by that app's own uid (e.g. `u0_a134:ext_data_rw`).

### The root channel: pservice

Retroid ships a stock root daemon called `pservice` (init service, `u:r:pservice:s0`, uid 0,
class core, started disabled on boot). `PServiceBridgeV2` in `com.rp.settings` dispatches
scripts to it via the "Run script as Root" UI. Key behaviors discovered by reverse engineering:

- Runs the script **one physical line at a time**, each in a separate root shell with **no
  shared state** (no variables, no multi-line constructs across lines).
- **Waits for each line's output pipe to close** before dispatching the next.
- A backgrounded **compound** command (`{ … } &` or `a || b &`) spawns a subshell that holds
  pservice's pipe (fd 11) open, **hanging the progress dialog at 100%**.
- A backgrounded **simple** command with its own redirects (`cmd </dev/null >file 2>&1 &`)
  does NOT hang it — the pipe closes when the line's main shell exits.
- `RunScriptActivity` is **non-exported** with **no boot receiver** — there is no way to
  auto-run a root script at boot without actually rooting the device.

### Approaches tried for Android/data offloading

| # | Approach | Result | Why |
|---|----------|--------|-----|
| 1 | **Plain exfat bind** (`mount --bind <SD>/<pkg> <Android/data/pkg>`) | **Failed** | Bind appears on the app-facing path, but the app gets `Permission denied`. exfat forces `media_rw:media_rw` ownership; the app (e.g. uid 10127) is neither the owner nor in the `media_rw` group. |
| 2 | **exfat bind + remount uid** (`mount -o remount,bind,uid=10134`) | **Failed** | `Invalid argument` — exfat does not support uid remount on bind mounts. |
| 3 | **Adoptable storage** (`sm partition disk:179,0 private`) | **Not tested** | Would reformat the SD card, destroying existing data. `sm has-adoptable` returns true, so the hardware supports it, but it's destructive. |
| 4 | **ext4 image on SD** (loop-mount + bind) | **Works** | Create an ext4 filesystem image file on the exfat SD card, loop-mount it, copy data with `cp -a` (preserves Unix ownership), bind-mount back onto `Android/data/<pkg>`. |

### Why the ext4 image approach works

1. **ext4 preserves ownership**: Unlike exfat, ext4 stores per-file uid/gid. `cp -a` from
   the f2fs internal dir to the ext4 image preserves the app's ownership (e.g.
   `u0_a127:ext_data_rw` mode `2770`).
2. **Loop device propagates through mount namespaces**: The bind done in the init namespace
   (pid 1, where pservice runs) propagates to the zygote namespace and all app processes
   forked from it. Confirmed by checking `/proc/<app_pid>/mountinfo`.
3. **Apps can read and write**: Verified that apps both read existing data and write new data
   (Vulkan shader caches, downloaded assets) to the ext4 image.
4. **SELinux denials are non-fatal**: The loop device gets context `u:object_r:unlabeled:s0`,
   which triggers `avc: denied { search }` and `{ write }` audit logs. These are **allowed**
   because SELinux is Permissive (the Retroid default).

### ext4 image technical details

- **Image creation**: `mke2fs -t ext4 -I 256 -O project,quota -E quotatype=prjquota`
  (project quotas match Android's storage expectations).
- **Sizing**: 1.5× the data size, minimum 50 MB, capped at SD free space minus 500 MB.
- **Preallocated**: `dd if=/dev/zero` (not sparse — exfat has no sparse file support).
- **Boot recovery**: `e2fsck -p` runs before each mount to recover from unclean shutdowns
  (the handheld gets powered off without unmounting).
- **Loop device tracking**: `losetup -j <img>` to find the device for a specific image
  (never `losetup -D`, which detaches all loop devices on the system).
- **Path length**: toybox `losetup` has a 64-byte path limit, so images are stored at
  `<SD>/rl/<pkg>.img` (short directory name) instead of a longer path.
- **`resize2fs` is available** on the device if images need resizing later.

### Verified test results

| Test | Device | Result |
|------|--------|--------|
| Plain bind selftest (read + write-through) | RP6 | PASSED |
| ext4 image selftest (bind + write + ownership) | RP6 | PASSED |
| Drop Duchy add → launch → verify writes → restore | RP6 | PASSED (12 files, 6.5 MB) |
| PES add (6.5 GB, 57 files) → launch → 60 FPS gameplay | RP6 | PASSED |
| App process mountinfo shows loop device | RP6 | Confirmed |
| Writes land on ext4 image (VulkanPSO, CrossPromo) | RP6 | Confirmed |
| Internal space freed (90% → 83%, +6 GB) | RP6 | Confirmed |
| Restore with ownership intact | RP6 | PASSED |
| Boot reapply via boot.sh | RP6 | PASSED |

## Application Flowchart

```mermaid
%%{init: {
  'theme': 'base',
  'themeVariables': {
    'primaryColor': '#262626',
    'primaryTextColor': '#dbdbdb',
    'primaryBorderColor': '#00ff99',
    'lineColor': '#8d81ff',
    'secondaryColor': '#1f1f1f',
    'tertiaryColor': '#333'
  }
}}%%
flowchart LR
  subgraph HOST[Host Machine]
    H[retroidRootRunner.sh]
  end

  subgraph DEVICE[Retroid Device]
    E[entrypoint.sh]
    R[runner.sh 🔁]
    C[run cmd.run contents]
    K[break loop, cleanup pid]
    O[output.log]

    E -->|spawn runner.sh as root| R
    R -->|cmd detected| C
    R -->|stop detected| K
    C -->|append stdout and exit marker| O
    K -->|append stop and loop exited logs| O
  end

  H -->|command| R
  H -->|kill| R
  O -->|poll and read| H
```

## Notes / Use Cases

- A hung command in `cmd.run` blocks the loop until it returns; wrap risky
  commands with `timeout`
- `output.log` isn't rotated, clear it if left running long
- Anything that can write to the `cmd` file can run commands as root while the process is running, be careful
