# Retroid SD Link

**Use your SD card for game data on a stock Retroid. No root, no reformatting.**

> [!WARNING]
> This project runs commands as root through Retroid's built-in "Run script as Root" feature.
> Read the scripts before you run them.This still experimental use at your own risk.

## Your SD card is 400 GB. Your games still say "storage full."

Modern emulators and ports keep gigabytes of data in `Android/data` and `Android/obb`.
Android walls those folders off, so they can't be moved to an exfat SD card, and the usual advice
is "root the device" or "format the card as internal storage and lose everything on it."

Retroid SD Link does neither. It moves a game's data into an **ext4 image on your SD card** and
mounts it back where the game expects it. The game never notices, and the rest of your card stays
as it is.

Tested on a Retroid Pocket 6 and maybe work also in AYN

## Features

- **Offload Android Data / OBB to the SD card (through a link).** Pick a game's `Android/data` or
  `Android/obb` folder, or an app's private data (like GameNative's). The app copies it into an ext4
  image on the SD card, checks the copy, deletes the internal one, and mounts the image back at the
  original path. The game still reads and writes the same place. Games you haven't opened yet can be
  linked first, with 5, 10, 20 or 40 GB reserved. Links need one tap of `entrypoint.sh` after each reboot.
- **Link any internal folder to the SD card.** Browse internal storage, such as `Roms`, and link it.
  A folder with files is copied and verified first; an empty one is just linked.
- **Split the card, then move and install games on it.** The **SD card** tab splits it into a
  portable part (normal files, readable on a PC) and an adoptable part (encrypted game storage).
  Then move installed games onto the card, or install an APK straight to internal storage or the
  card from the **Install** tab. This needs no boot tap, but splitting erases the card, and games on
  the game part stop working if the card is removed.
  See [the notes](docs/TECHNICAL.md#apps-on-the-sd-card-adoptable-storage).
- **Safe by design.** Nothing is deleted from internal storage until the copy is verified. It rejects
  folder names the SD card can't store and overlapping links, leaves SELinux in Permissive mode, and
  marks games Android can't move as "(can't be moved)". Not risk-free: it runs as root, a link not
  mounted after a reboot makes a game start with empty data, and splitting the card wipes it.
  Back up first.
- **Battery & Perf tab.** Switches that use the root helper:
  - *Save battery while asleep* (off by default): after the screen has been off for 5-30 minutes, Wi-Fi and
    Bluetooth turn off, and they turn back on at wake. It does nothing while charging or playing audio and
    restores only what it switched off. Downloads and notifications wait while the device sleeps.
  - *Deep sleep (Doze)*, *Turn Wi-Fi on near saved networks* and *Open Wi-Fi notifications*. Doze resets at
    every boot, so the app puts it back on each `entrypoint.sh` or `boot.sh` tap.
  - Block chosen apps from running in the background, and pre-compile an app so it starts faster.

  The sleep saver runs with the helper, so it needs the `entrypoint.sh` tap after each boot.
- **Progress bar.** Linking, restoring and moving a game show a progress bar with how much has been copied.
- **Status and recovery.** Every link shows MOUNTED or NOT MOUNTED, with Verify all, Restore and
  Unlink. A boot reminder notification and a guided setup tell you what to tap next.

## Quick start

No computer cable, `adb` or USB debugging needed on the Retroid.

1. **Install the app.** Build `app/build/RetroidSDLink.apk` once with `app/build.sh` (needs the
   Android SDK), copy it to the Retroid, tap it, and allow installs from unknown sources.
2. **Open Retroid SD Link.** It starts on **Home**, which shows the next step. Allow all-files
   access, switch the toggle on, and press back. The app installs its own scripts.
3. **Start the root runner.** Home's next step takes you to **Handheld Settings > Advanced > Run
   script as Root**; pick `/sdcard/retroid-sd-link/entrypoint.sh`.
4. Back in the app, open **Games** and tap a game to see how to move it.

Tabs: **Home** (next step, storage meters), **Games** (biggest first, best way to move each),
**Install** (APKs to internal or SD card), **SD card** (set up the game part) and **More**
(moved data, pick any folder, setup help).

> [!IMPORTANT]
> ## Every time you reboot, do this before opening your games
>
> Your links do not survive a restart. Android gives no way to run a root script on boot, so you
> re-apply them with one tap:
>
> 1. **Settings > Handheld Settings > Advanced > Run script as Root**
> 2. Pick `/sdcard/retroid-sd-link/entrypoint.sh` (re-links everything **and** starts the runner
>    the app needs), or `boot.sh` (re-links and exits, leaving no root process running).
> 3. Open Retroid SD Link and check **More > Moved data** shows **MOUNTED** (or run **Verify all**).
>
> **Skip it and the game starts with empty data.** It may re-download gigabytes into your
> internal storage, and that link will refuse to mount until you move the new files out.
> If that happens, delete or move the new files from that game's `Android/data` folder, then tap
> the script again.
>
> When you are done managing links, press **Stop runner** (More > Setup help). While the
> runner is on, anything that can write its command file gets root.

## Good to know

- Needs **SELinux Permissive**, which is the Retroid default. Don't turn on "Force SeLinux".
- If a game won't see its data after a reboot, the link isn't mounted yet: tap the script above.
- The app can't get root by itself. It talks to the runner you start from Settings.
- Links move a game's *data*. To move the installed game itself (its APK), prepare the SD card in the
  **SD card** tab first; splitting erases the card, and to undo the split you erase it again.
- Splitting makes the game part encrypted and tied to this device. If the card is pulled, games on it
  stop until it is back. Keep ROMs and anything you care about on the normal part.
- Moving a big game to the card runs at the card's write speed (about 7 MB/s on the one tested: a 5 GB game took 12 minutes).
- After you split the card, Android stops the helper. Start it again from Handheld Settings.
- Folders under plain `/sdcard` (like `Roms`) work too: **More > Pick a folder** lets you pick one. A non-empty folder is copied, verified, then removed from internal storage; an empty one is just linked.
- Installed games that have **never been opened** are listed too ("no data folder yet"), so you can link them before their first run and avoid ever filling internal storage.
- After a reboot the app posts a notification until you've run `entrypoint.sh` or `boot.sh` (only if you have links). Allow notifications when asked.

More detail, the research behind the approach, and the command-line tools are in
[docs/TECHNICAL.md](docs/TECHNICAL.md).

## Credits

- **[tonytwostep/retroidRootRunner](https://github.com/tonytwostep/retroidRootRunner)**: the
  original persistent root command bridge this project is built on.
- Developed with [Claude Code](https://claude.com/claude-code).
