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

<p align="center">
  <img src="docs/screenshots/links-landscape.png" width="640" alt="Links screen with verify output">
  
</p>
<p align="center">
  <img src="docs/screenshots/links-portrait.png" width="260" alt="Links screen, portrait">
  
</p>

*Screenshots are from an Android emulator with sample data, running the same UI as the Retroid.*

## Features:

- **Offload a game:** pick the biggest folders from a list and move them with one tap. Nothing
  is deleted from internal storage until the copy is verified.
- **Choose any folder:** browse internal storage and link any folder to the SD card. Non-empty
  folders are copied and verified first; empty ones are just linked.
- **Link games before they run:** installed games that have never been opened are listed, so you
  can reserve their space (5, 10, 20 or 40 GB) before the first launch.
- **See what is linked:** a mount status for every link, plus Verify all, Restore and Unlink.
- **Guided setup:** a checklist that shows what is missing and what to tap after each boot.
- **Boot reminder:** a notification until you run `entrypoint.sh` or `boot.sh` after a reboot,
  shown only when you have links.
- **Safe by design:** rejects folder names the SD card can't store and overlapping links, and
  leaves SELinux in Permissive mode.

## Quick start

No computer cable, `adb` or USB debugging needed on the Retroid.

1. **Install the app.** Build `app/build/RetroidSDLink.apk` once with `app/build.sh` (needs the
   Android SDK), copy it to the Retroid, tap it, and allow installs from unknown sources.
2. **Open Retroid SD Link.** It lands on the Guide. Tap **Grant** next to "All-files access", switch
   the toggle on, and press back. The app installs its own scripts.
3. **Start the root runner.** Tap **Open Handheld Settings**, then **Advanced > Run script as
   Root** and pick `/sdcard/retroidRootRunner/entrypoint.sh`.
4. Back in the app, open **Offload** and tap a game.

> [!IMPORTANT]
> ## Every time you reboot, do this before opening your games
>
> Your links do not survive a restart. Android gives no way to run a root script on boot, so you
> re-apply them with one tap:
>
> 1. **Settings > Handheld Settings > Advanced > Run script as Root**
> 2. Pick `/sdcard/retroidRootRunner/entrypoint.sh` (re-links everything **and** starts the runner
>    the app needs), or `boot.sh` (re-links and exits, leaving no root process running).
> 3. Open Retroid SD Link and check the Links tab shows **MOUNTED** (or run **Verify all**).
>
> **Skip it and the game starts with empty data.** It may re-download gigabytes into your
> internal storage, and that link will refuse to mount until you move the new files out.
> If that happens, delete or move the new files from that game's `Android/data` folder, then tap
> the script again.
>
> When you are done managing links, press **Stop runner** in the app's Guide tab. While the
> runner is on, anything that can write its command file gets root.

## Good to know

- Needs **SELinux Permissive**, which is the Retroid default. Don't turn on "Force SeLinux".
- If a game won't see its data after a reboot, the link isn't mounted yet: tap the script above.
- The app can't get root by itself. It talks to the runner you start from Settings.
- Folders under plain `/sdcard` (like `Roms`) work too: **Offload > Choose any folder** lets you pick one. A non-empty folder is copied, verified, then removed from internal storage; an empty one is just linked.
- Installed games that have **never been opened** are listed too ("no data folder yet"), so you can link them before their first run and avoid ever filling internal storage.
- After a reboot the app posts a notification until you've run `entrypoint.sh` or `boot.sh` (only if you have links). Allow notifications when asked.

More detail, the research behind the approach, and the command-line tools are in
[docs/TECHNICAL.md](docs/TECHNICAL.md).

## Credits

- **[tonytwostep/retroidRootRunner](https://github.com/tonytwostep/retroidRootRunner)**: the
  original persistent root command bridge this project is built on.
- Developed with [Claude Code](https://claude.com/claude-code).
