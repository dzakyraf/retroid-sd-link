package com.dzakyraf.retroid_sd_link;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.StatFs;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.SeekBar;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {
    private static final String LINK = "sh /sdcard/retroid-sd-link/link.sh ";
    private static final Pattern LIST_LINE = Pattern.compile("^(.+?)  \\[(ext4-image|plain)\\]  \\[(MOUNTED|not mounted)\\]$");
    private static final String STORE = "sh /sdcard/retroid-sd-link/storage.sh ";
    private static final String TUNE = "sh /sdcard/retroid-sd-link/tune.sh ";
    private static final int HOME = 0, GAMES = 1, INSTALL = 2, SDCARD = 3, BATTERY = 4, MORE = 5;   // main tabs
    private static final int LINKS = 0, OFFLOAD = 1, GUIDE = 2;                       // pages inside More

    private final ExecutorService ex = Executors.newSingleThreadExecutor();
    private final Map<String, String> env = new HashMap<>();
    private final List<String[]> links = new ArrayList<>();   // rel, mode, state
    private List<String[]> offloadRows;                        // null = not scanned yet
    private List<String[]> privateRows = new ArrayList<>();    // unlinked app-private data (private/<pkg>)
    private final Set<String> existing = new HashSet<>();      // every Android/{data,obb}/<pkg> dir that exists
    private final List<String[]> vols = new ArrayList<>();      // kind, uuid, state, size_kb, free_kb
    private final Map<String, String> tune = new HashMap<>();   // tune.sh status: doze, wifi_wakeup, wifi_prompt
    private final List<String[]> disks = new ArrayList<>();     // id, size_kb (SD cards that can be split)
    private List<String[]> appRows;                             // pkg, location (internal|uuid), kb, fixed ("" or "fixed" = cannot be moved); null = not scanned
    private List<File> apkFiles;                                // null = not scanned
    private final Map<String, PackageInfo> apkInfo = new HashMap<>();
    private String browse;                                     // folder picker: null = closed, "" = /sdcard
    private volatile boolean busy;
    private String runTitle = "";                                 // title of the running exec, shown above its progress
    private boolean runnerOn;
    private int tab = HOME;
    private int moreSub = LINKS;

    private Ui ui;
    private LinearLayout content, consoleCard;
    private TextView consoleTitle, console;
    private ProgressBar progress;
    private final View[] navs = new View[6];

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ui = new Ui(this);
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);

        LinearLayout root = new LinearLayout(this);
        root.setBackgroundColor(Ui.BG);
        root.addView(buildRail(), Ui.lp(ui.dp(84), -1));

        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.VERTICAL);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(ColorStateList.valueOf(Ui.ACCENT));
        progress.setProgressTintList(ColorStateList.valueOf(Ui.ACCENT));
        progress.setProgressBackgroundTintList(ColorStateList.valueOf(Ui.ACCENT_DIM));
        progress.setVisibility(View.INVISIBLE);
        main.addView(progress, Ui.lp(-1, ui.dp(5)));

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(ui.dp(20), ui.dp(16), ui.dp(20), ui.dp(16));
        ScrollView sv = new ScrollView(this);
        sv.addView(content);
        main.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));

        consoleCard = ui.card();
        consoleCard.setVisibility(View.GONE);
        consoleTitle = ui.text("Output", 12, Ui.DIM, true);
        consoleTitle.setOnClickListener(v -> console.setVisibility(console.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        consoleCard.addView(consoleTitle);
        console = ui.mono("", 12, Ui.TEXT);
        ScrollView cs = new ScrollView(this);
        cs.addView(console);
        consoleCard.addView(cs, Ui.margin(Ui.lp(-1, ui.dp(64)), 0, ui.dp(6), 0, 0));
        main.addView(Ui.margin(consoleCard, ui.dp(16), 0, ui.dp(16), ui.dp(12)));

        root.addView(main, new LinearLayout.LayoutParams(0, -1, 1));
        setContentView(root);

        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        Reminder.schedule(this);
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        render();
    }

    @Override
    public void onBackPressed() {
        if (tab == MORE && moreSub == OFFLOAD && browse != null) {
            browse = browse.contains("/") ? browse.substring(0, browse.lastIndexOf('/')) : browse.isEmpty() ? null : "";
            render();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        Reminder.check(this, false);
        refresh();
    }

    // ---------- navigation rail ----------

    private View buildRail() {
        LinearLayout rail = new LinearLayout(this);
        rail.setOrientation(LinearLayout.VERTICAL);
        rail.setGravity(Gravity.CENTER_HORIZONTAL);
        rail.setBackgroundColor(Ui.SURFACE);
        rail.setPadding(0, ui.dp(16), 0, ui.dp(16));

        int[] icons = {R.drawable.ic_home, R.drawable.ic_apps, R.drawable.ic_download, R.drawable.ic_sd, R.drawable.ic_battery, R.drawable.ic_guide};
        String[] names = {"Home", "Games", "Install", "SD card", "Battery", "More"};
        for (int i = 0; i < 6; i++) {
            final int t = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setClickable(true);
            item.setFocusable(true);
            item.setTag(new Object[]{ui.icon(icons[i], Ui.DIM, 22), ui.text(names[i], 11, Ui.DIM, true)});
            item.addView((View) ((Object[]) item.getTag())[0]);
            item.addView(Ui.margin((View) ((Object[]) item.getTag())[1], 0, ui.dp(3), 0, 0));
            item.setOnClickListener(v -> { tab = t; browse = null; if (!busy) consoleCard.setVisibility(View.GONE); render(); });
            navs[i] = item;
            rail.addView(Ui.margin(item, 0, 0, 0, ui.dp(4)), Ui.lp(ui.dp(68), ui.dp(58)));
        }
        return rail;
    }

    private void styleNav() {
        for (int i = 0; i < 6; i++) {
            boolean sel = i == tab;
            Object[] parts = (Object[]) navs[i].getTag();
            ((android.widget.ImageView) parts[0]).setColorFilter(sel ? Ui.ACCENT : Ui.DIM);
            ((TextView) parts[1]).setTextColor(sel ? Ui.ACCENT : Ui.DIM);
            navs[i].setBackground(ui.interactive(sel ? Ui.ACCENT_DIM : 0x00000000, 14, sel ? Ui.ACCENT_DIM : 0x00000000));
        }
    }

    // ---------- state ----------

    private void refresh() { refresh(false); }

    private void refresh(boolean rescan) {
        if (rescan) { offloadRows = null; appRows = null; }
        if (!Environment.isExternalStorageManager()) {
            runnerOn = false;
            tab = HOME;
            render();
            return;
        }
        installScripts();
        if (content.getChildCount() == 0) { // first open: don't sit blank while the helper is checked
            content.addView(ui.text("Checking your setup...", 18, Ui.DIM, true));
            setBusy(true);
        }
        ex.execute(() -> {
            Bridge.Result ping = Bridge.run("echo pong", 4, null);
            runnerOn = ping.code == 0 && ping.out.contains("pong");
            env.clear();
            links.clear();
            vols.clear();
            disks.clear();
            tune.clear();
            if (runnerOn) {
                for (String l : Bridge.run(STORE + "volumes", 20, null).out.split("\n")) {
                    String[] p = l.trim().split("\\|");
                    if (p.length == 6 && p[0].equals("VOL")) vols.add(new String[]{p[1], p[2], p[3], p[4], p[5]});
                    else if (p.length == 3 && p[0].equals("DISK")) disks.add(new String[]{p[1], p[2]});
                }
                for (String l : Bridge.run(TUNE + "status", 20, null).out.split("\n")) {
                    String[] p = l.trim().split("\\|");
                    if (p.length == 3 && p[0].equals("T")) tune.put(p[1], p[2]);
                }
                for (String l : Bridge.run(LINK + "info", 20, null).out.split("\n")) {
                    String[] p = l.trim().split("\\|", 3);
                    if (p.length == 3 && p[0].equals("ENV")) env.put(p[1], p[2]);
                }
                for (String l : Bridge.run(LINK + "list", 20, null).out.split("\n")) {
                    Matcher m = LIST_LINE.matcher(l.trim());
                    if (m.matches()) links.add(new String[]{m.group(1), m.group(2), m.group(3)});
                }
            }
            ui(() -> { if (!busy) setBusy(false); render(); });
        });
    }

    private void render() {
        styleNav();
        content.removeAllViews();
        if (tab == HOME) renderHome();
        else if (tab == GAMES) renderGames();
        else if (tab == INSTALL) renderInstall();
        else if (tab == SDCARD) renderSdCard();
        else if (tab == BATTERY) renderBattery();
        else if (moreSub == LINKS) renderLinks();
        else if (moreSub == OFFLOAD) renderOffload();
        else renderGuide();
    }

    private int mountedCount() {
        int n = 0;
        for (String[] l : links) if (l[2].equals("MOUNTED")) n++;
        return n;
    }

    private void header(String title, String sub) {
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(ui.text(title, 24, Ui.TEXT, true));
        titles.addView(Ui.margin(ui.text(sub, 13, Ui.DIM, false), 0, ui.dp(2), 0, 0));

        LinearLayout chips = new LinearLayout(this);
        chips.addView(ui.chip(runnerOn ? "Helper on" : "Helper off", runnerOn ? Ui.OK : Ui.BAD));
        if (runnerOn) {
            if (tab == MORE) {
                chips.addView(Ui.margin(ui.chip("SD " + mb(env.get("sd_free_mb")) + " free", Ui.ACCENT), ui.dp(8), 0, 0, 0));
                chips.addView(Ui.margin(ui.chip("Internal " + mb(env.get("int_free_mb")) + " free", Ui.ACCENT), ui.dp(8), 0, 0, 0));
            }
            boolean perm = "Permissive".equals(env.get("selinux"));
            if (!perm && env.get("selinux") != null && !env.get("selinux").isEmpty()) chips.addView(Ui.margin(ui.chip("SELinux " + env.get("selinux"), Ui.WARN), ui.dp(8), 0, 0, 0));
        }
        View chipScroll = ui.hscroll(chips);

        boolean wide = getResources().getConfiguration().screenWidthDp >= 700;
        LinearLayout h = new LinearLayout(this);
        h.setGravity(Gravity.CENTER_VERTICAL);
        if (wide) {
            h.addView(titles, Ui.margin(Ui.lp(-2, -2), 0, 0, ui.dp(24), 0));
            h.addView(chipScroll, new LinearLayout.LayoutParams(0, -2, 1));
        } else {
            h.setOrientation(LinearLayout.VERTICAL);
            h.addView(titles);
            h.addView(chipScroll, Ui.margin(Ui.lp(-1, -2), 0, ui.dp(12), 0, 0));
        }
        content.addView(Ui.margin(h, 0, 0, 0, ui.dp(16)));
        if (tab == MORE) content.addView(moreTabs());
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    private View gap() { return Ui.margin(new View(this), 0, 0, 0, ui.dp(12)); }

    // ---------- Links ----------

    private void renderLinks() {
        header("Moved data", runnerOn ? mountedCount() + " of " + links.size() + " moved folders are connected" : "The helper is not running");
        if (!runnerNeeded()) return;

        LinearLayout bar = row();
        bar.addView(ui.button("Verify all", Ui.PRIMARY, v -> exec("Verify all", LINK + "verify", 600, null)));
        bar.addView(Ui.margin(ui.button("Re-apply", Ui.SECONDARY, v -> exec("Re-apply links", LINK + "apply", 600, () -> refresh(false))), ui.dp(8), 0, 0, 0));
        bar.addView(Ui.margin(ui.button("Self-test", Ui.SECONDARY, v -> exec("Self-test", LINK + "selftest", 600, null)), ui.dp(8), 0, 0, 0));
        bar.addView(Ui.margin(ui.button("Refresh", Ui.SECONDARY, v -> refresh(true)), ui.dp(8), 0, 0, 0));
        content.addView(Ui.margin(ui.hscroll(bar), 0, 0, 0, ui.dp(16)));

        if (links.isEmpty()) {
            LinearLayout empty = ui.card();
            empty.setGravity(Gravity.CENTER_HORIZONTAL);
            empty.setPadding(ui.dp(20), ui.dp(28), ui.dp(20), ui.dp(28));
            empty.addView(ui.avatar(null, "+", 56));
            empty.addView(Ui.margin(ui.text("No links yet", 18, Ui.TEXT, true), 0, ui.dp(14), 0, 0));
            TextView sub = ui.text("Move a game's data to the SD card to free internal storage. It keeps working as before.", 13, Ui.DIM, false);
            sub.setGravity(Gravity.CENTER);
            empty.addView(Ui.margin(sub, 0, ui.dp(6), 0, ui.dp(16)));
            empty.addView(ui.button("Move a game", Ui.PRIMARY, v -> { tab = GAMES; render(); }));
            content.addView(empty);
            return;
        }
        for (String[] l : links) content.addView(linkCard(l));
    }

    private View linkCard(String[] l) {
        final String rel = l[0];
        boolean mounted = l[2].equals("MOUNTED");
        String name = label(rel);

        LinearLayout card = ui.card();
        LinearLayout top = row();
        top.addView(ui.avatar(appIcon(rel), name, 44));
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        TextView title = ui.text(name, 16, Ui.TEXT, true);
        title.setSingleLine();
        title.setEllipsize(TextUtils.TruncateAt.END);
        TextView sub = ui.mono(rel, 11, Ui.DIM);
        sub.setSingleLine();
        sub.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        names.addView(title);
        names.addView(Ui.margin(sub, 0, ui.dp(2), 0, 0));
        top.addView(names, Ui.margin(new LinearLayout.LayoutParams(0, -2, 1), ui.dp(12), 0, ui.dp(8), 0));

        LinearLayout tags = new LinearLayout(this);
        tags.setOrientation(LinearLayout.VERTICAL);
        tags.setGravity(Gravity.END);
        tags.addView(ui.tag(rel.startsWith("private/") ? "PRIVATE" : l[1].equals("ext4-image") ? "EXT4" : "PLAIN", Ui.ACCENT));
        tags.addView(Ui.margin(ui.tag(mounted ? "MOUNTED" : "NOT MOUNTED", mounted ? Ui.OK : Ui.WARN), 0, ui.dp(4), 0, 0));
        top.addView(tags);
        card.addView(top);

        LinearLayout actions = row();
        actions.addView(ui.button("Restore to internal", Ui.SECONDARY, v -> confirm("Restore " + name + "?",
                "Copies " + rel + " back to internal storage and removes the link. The copy on the SD card is kept.",
                "Restore", false, () -> exec("Restore " + rel, LINK + "restore '" + rel + "'", 21600, () -> refresh(true)))));
        actions.addView(Ui.margin(ui.button("Unlink", Ui.DANGER, v -> confirm("Unlink " + name + "?",
                "Unbinds the folder. Data stays on the SD card, but the game sees an empty folder until you re-link.",
                "Unlink", true, () -> exec("Unlink " + rel, LINK + "remove '" + rel + "'", 120, () -> refresh(true)))), ui.dp(8), 0, 0, 0));
        card.addView(Ui.margin(ui.hscroll(actions), 0, ui.dp(12), 0, 0));
        return Ui.margin(card, 0, 0, 0, ui.dp(12));
    }

    // ---------- Offload ----------

    private void renderOffload() {
        header("Pick a folder", browse == null ? "Advanced: move a single folder to the SD card" : "Choose a folder to move to the SD card");
        if (!runnerNeeded()) return;
        if (browse != null) { renderBrowser(); return; }
        if (offloadRows == null) {
            LinearLayout scanning = ui.card();
            scanning.addView(ui.text("Scanning Android/data and Android/obb...", 14, Ui.DIM, false));
            content.addView(scanning);
            if (!busy) scan();
            return;
        }
        LinearLayout bar = row();
        bar.addView(ui.button("Choose any folder", Ui.PRIMARY, v -> { browse = ""; render(); }));
        bar.addView(Ui.margin(ui.button("Rescan", Ui.SECONDARY, v -> { offloadRows = null; render(); }), ui.dp(8), 0, 0, 0));
        content.addView(Ui.margin(ui.hscroll(bar), 0, 0, 0, ui.dp(16)));

        content.addView(section("Game data on internal storage"));
        if (offloadRows.isEmpty()) {
            LinearLayout none = ui.card();
            none.addView(ui.text("Nothing big left on internal storage", 16, Ui.TEXT, true));
            none.addView(Ui.margin(ui.text("No unlinked app folder is larger than 20 MB.", 13, Ui.DIM, false), 0, ui.dp(4), 0, 0));
            content.addView(Ui.margin(none, 0, 0, 0, ui.dp(12)));
        } else {
            long max = num(offloadRows.get(0)[2]);
            for (String[] p : offloadRows) {
                final String rel = p[1];
                final long kb = num(p[2]);
                final String name = label(rel);
                content.addView(entryCard(rel, name, ui.text(size(kb), 16, Ui.TEXT, true), ui.bar(kb / (float) max, Ui.ACCENT),
                        v -> confirm("Move " + name + " to the SD card?",
                                size(kb) + " will be copied into an ext4 image of about 1.5x that size on the SD card, verified, "
                                        + "then deleted from internal storage. The game is force-stopped first.\n\n"
                                        + "This can take many minutes. Keep the screen on and leave the runner running.",
                                "Move", false, () -> exec("Offload " + rel, LINK + "add '" + rel + "'", 21600, () -> refresh(true)))));
            }
        }

        if (!privateRows.isEmpty()) {
            content.addView(section("App-private data (advanced)"));
            content.addView(Ui.margin(ui.text("Some apps keep their big files in private storage instead of Android/data, "
                    + "so they can't be seen above. Moving it works, but read the warning first.", 13, Ui.DIM, false), 0, 0, 0, ui.dp(12)));
            long pmax = num(privateRows.get(0)[2]);
            for (String[] p : privateRows) {
                final String rel = p[1];
                final long kb = num(p[2]);
                final String name = label(rel);
                content.addView(entryCard(rel, name, ui.text(size(kb), 16, Ui.TEXT, true), ui.bar(kb / (float) pmax, Ui.WARN),
                        v -> confirm("Move " + name + "'s private data to the SD card?",
                                size(kb) + " of the app's own storage will be copied into an ext4 image on the SD card, verified, then "
                                        + "deleted from internal storage. The app is force-stopped first.\n\n"
                                        + "After EVERY reboot, run entrypoint.sh or boot.sh before opening this app. Otherwise it starts "
                                        + "with empty data. If the SD card is removed, the app loses its data.\n\n"
                                        + "Don't use this for apps that must run in the background or at boot.",
                                "Move", true, () -> exec("Offload " + rel, LINK + "add '" + rel + "'", 21600, () -> refresh(true)))));
            }
        }

        List<ApplicationInfo> fresh = appsWithoutData();
        if (!fresh.isEmpty()) {
            content.addView(section("Installed apps with no data folder yet"));
            content.addView(Ui.margin(ui.text("Android only creates a game's folder the first time it runs. Link it now and "
                    + "its first run writes straight to the SD card.", 13, Ui.DIM, false), 0, 0, 0, ui.dp(12)));
            for (ApplicationInfo a : fresh) {
                final String rel = "Android/data/" + a.packageName;
                final String name = label(rel);
                content.addView(entryCard(rel, name, ui.tag("NO DATA YET", Ui.WARN), null, v -> reserve(rel, name)));
            }
        }
    }

    private void scan() {
        busy = true;
        setBusy(true);
        ex.execute(() -> {
            Bridge.Result r = Bridge.run(LINK + "sizes", 300, null);
            List<String[]> rows = new ArrayList<>(), priv = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (String l : r.out.split("\n")) {
                String[] p = l.trim().split("\\|");
                if (p.length != 4 || !p[0].equals("SIZE") || !safe(p[1])) continue;
                boolean isPriv = p[1].startsWith("private/");
                if (!isPriv) seen.add(p[1]);
                if (p[3].equals("0") && num(p[2]) > 20 * 1024) (isPriv ? priv : rows).add(p);
            }
            Collections.sort(rows, (a, c) -> Long.compare(num(c[2]), num(a[2])));
            Collections.sort(priv, (a, c) -> Long.compare(num(c[2]), num(a[2])));
            ui(() -> {
                busy = false;
                setBusy(false);
                existing.clear();
                existing.addAll(seen);
                offloadRows = rows;
                privateRows = priv;
                if (tab == GAMES || (tab == MORE && moreSub == OFFLOAD)) render();
            });
        });
    }

    private View section(String title) {
        return Ui.margin(ui.text(title, 15, Ui.TEXT, true), 0, ui.dp(4), 0, ui.dp(10));
    }

    /** A tappable row: app icon or letter tile, name, path, a right-hand widget and an optional line below. */
    private View entryCard(String rel, String name, View right, View below, View.OnClickListener l) {
        return entryCard(rel, name, right, below, l, appIcon(rel));
    }

    private View entryCard(String rel, String name, View right, View below, View.OnClickListener l, Drawable icon) {
        LinearLayout card = ui.tappableCard(l);
        LinearLayout top = row();
        top.addView(ui.avatar(icon, name, 44));
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        TextView title = ui.text(name, 16, Ui.TEXT, true);
        title.setSingleLine();
        title.setEllipsize(TextUtils.TruncateAt.END);
        names.addView(title);
        if (!rel.isEmpty()) {
            TextView sub = ui.mono(rel, 11, Ui.DIM);
            sub.setSingleLine();
            sub.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            names.addView(Ui.margin(sub, 0, ui.dp(2), 0, 0));
        }
        top.addView(names, Ui.margin(new LinearLayout.LayoutParams(0, -2, 1), ui.dp(12), 0, ui.dp(8), 0));
        top.addView(right);
        card.addView(top);
        if (below != null) card.addView(Ui.margin(below, 0, ui.dp(12), 0, 0));
        return Ui.margin(card, 0, 0, 0, ui.dp(12));
    }

    /** Installed, launchable, non-system apps whose Android/data folder does not exist yet. */
    private List<ApplicationInfo> appsWithoutData() {
        PackageManager pm = getPackageManager();
        Set<String> linked = new HashSet<>();
        for (String[] l : links) linked.add(l[0]);
        List<ApplicationInfo> out = new ArrayList<>();
        for (ApplicationInfo a : pm.getInstalledApplications(0)) {
            String rel = "Android/data/" + a.packageName;
            if ((a.flags & ApplicationInfo.FLAG_SYSTEM) == 0 && !a.packageName.equals(getPackageName()) && safe(rel)
                    && pm.getLaunchIntentForPackage(a.packageName) != null && !existing.contains(rel) && !linked.contains(rel))
                out.add(a);
        }
        Collections.sort(out, (x, y) -> label("Android/data/" + x.packageName).compareToIgnoreCase(label("Android/data/" + y.packageName)));
        return out;
    }

    private void reserve(String rel, String name) {
        final String[] labels = {"5 GB", "10 GB", "20 GB", "40 GB"};
        final int[] mb = {5120, 10240, 20480, 40960};
        AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Space to reserve for " + name)
                .setItems(labels, (dlg, i) -> exec("Link " + rel, LINK + "add '" + rel + "' " + mb[i], 21600, () -> refresh(true)))
                .setNegativeButton("Cancel", null).create();
        d.show();
        d.getWindow().setBackgroundDrawable(ui.shape(Ui.SURFACE, 20, Ui.STROKE, 1));
        d.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Ui.DIM);
    }

    // ---------- Apps (adoptable SD storage) ----------

    private String[] appVolume() {
        for (String[] v : vols) if (v[0].equals("private") && v[2].equals("mounted")) return v;
        return null;
    }

    private String where(String loc) { return loc.equals("internal") ? "Internal" : "SD card"; }

    // ---------- shared pieces ----------

    private View moreTabs() {
        String[] names = {"Moved data", "Pick a folder", "Setup help"};
        LinearLayout seg = row();
        for (int i = 0; i < 3; i++) {
            final int t = i;
            seg.addView(Ui.margin(ui.button(names[i], i == moreSub ? Ui.PRIMARY : Ui.SECONDARY, v -> { moreSub = t; browse = null; render(); }), i == 0 ? 0 : ui.dp(8), 0, 0, 0));
        }
        return Ui.margin(ui.hscroll(seg), 0, 0, 0, ui.dp(16));
    }

    /** The mounted SD card's normal (files) part, or null. */
    private File sdRoot() {
        File[] vs = new File("/storage").listFiles();
        if (vs != null) for (File v : vs) if (!v.getName().equals("emulated") && !v.getName().equals("self") && v.canRead()) return v;
        return null;
    }

    private void meter(LinearLayout card, String title, String text, float used, int color) {
        card.addView(Ui.margin(ui.text(title, 13, Ui.DIM, true), 0, ui.dp(10), 0, 0));
        card.addView(Ui.margin(ui.text(text, 16, Ui.TEXT, true), 0, ui.dp(2), 0, ui.dp(6)));
        card.addView(ui.bar(Math.max(0f, Math.min(1f, used)), color));
    }

    /** A highlighted "do this next" card. Secondary button is optional. */
    private View hero(int color, String title, String body, String primary, Runnable onPrimary, String secondary, Runnable onSecondary) {
        LinearLayout c = ui.card();
        c.setBackground(ui.shape(color == Ui.OK ? 0xFF12332B : color == Ui.WARN ? 0xFF3A2F10 : Ui.ACCENT_DIM, 16, color, 1));
        c.addView(ui.text(title, 18, Ui.TEXT, true));
        c.addView(Ui.margin(ui.text(body, 14, Ui.TEXT, false), 0, ui.dp(6), 0, ui.dp(14)));
        LinearLayout b = row();
        if (primary != null) b.addView(ui.button(primary, Ui.PRIMARY, v -> onPrimary.run()));
        if (secondary != null) b.addView(Ui.margin(ui.button(secondary, Ui.SECONDARY, v -> onSecondary.run()), primary == null ? 0 : ui.dp(8), 0, 0, 0));
        if (primary != null || secondary != null) c.addView(ui.hscroll(b));
        return Ui.margin(c, 0, 0, 0, ui.dp(16));
    }

    private View goal(int icon, String title, String desc, String tag, View.OnClickListener l) {
        LinearLayout card = ui.tappableCard(l);
        LinearLayout top = row();
        top.addView(ui.icon(icon, Ui.ACCENT, 28));
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.addView(ui.text(title, 16, Ui.TEXT, true));
        t.addView(Ui.margin(ui.text(desc, 13, Ui.DIM, false), 0, ui.dp(2), 0, 0));
        top.addView(t, Ui.margin(new LinearLayout.LayoutParams(0, -2, 1), ui.dp(16), 0, ui.dp(8), 0));
        if (tag != null) top.addView(ui.tag(tag, Ui.OK));
        card.addView(top);
        return Ui.margin(card, 0, 0, 0, ui.dp(12));
    }

    /** Dialog of big tappable choices, each {title, description, Runnable, optional tag}. */
    private void choices(String title, String sub, List<Object[]> opts) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), 0);
        if (sub != null) box.addView(Ui.margin(ui.text(sub, 13, Ui.DIM, false), 0, 0, 0, ui.dp(12)));
        final AlertDialog[] dlg = new AlertDialog[1];
        for (Object[] o : opts) {
            LinearLayout c = ui.tappableCard(v -> { dlg[0].dismiss(); ((Runnable) o[2]).run(); });
            LinearLayout head = row();
            head.addView(ui.text((String) o[0], 15, Ui.TEXT, true));
            if (o.length > 3 && o[3] != null) head.addView(Ui.margin(ui.tag((String) o[3], Ui.OK), ui.dp(8), 0, 0, 0));
            c.addView(head);
            c.addView(Ui.margin(ui.text((String) o[1], 13, Ui.DIM, false), 0, ui.dp(4), 0, 0));
            box.addView(Ui.margin(c, 0, 0, 0, ui.dp(10)));
        }
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        dlg[0] = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle(title).setView(sv).setNegativeButton("Cancel", null).create();
        dlg[0].show();
        dlg[0].getWindow().setBackgroundDrawable(ui.shape(Ui.SURFACE, 20, Ui.STROKE, 1));
        dlg[0].getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Ui.DIM);
    }

    private void openHandheldSettings() {
        try {
            startActivity(new Intent().setComponent(new ComponentName("com.rp.settings", "com.ro.settings.activity.MainSettingsActivity")));
        } catch (Exception e) {
            toast("Handheld Settings not found on this device");
        }
    }

    // ---------- Home ----------

    private void renderHome() {
        header("Home", "Keep your games on the SD card, not on internal storage");

        boolean granted = Environment.isExternalStorageManager();
        File sd = sdRoot();
        boolean hasLinks = !Reminder.linkedRels().isEmpty();
        if (!granted) {
            content.addView(hero(Ui.WARN, "Step 1: Allow file access",
                    "This app needs permission to see your files so it can move them. Tap Allow, switch the toggle on, then press Back.",
                    "Allow", () -> startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName()))), null, null));
        } else if (!runnerOn) {
            content.addView(hero(Ui.WARN, "Step 2: Turn on the helper",
                    "Android does not let normal apps move game folders, but your Retroid has a built-in tool that can. "
                            + "You start it once, and again after every restart:\n\n"
                            + "1. Tap Open Handheld Settings\n2. Advanced, then Run script as Root\n3. Pick /sdcard/retroid-sd-link/entrypoint.sh\n4. Come back here and tap Check again"
                            + (hasLinks ? "\n\nGames you moved to the SD card stay empty until you do this." : ""),
                    "Open Handheld Settings", this::openHandheldSettings, "Check again", this::refresh));
        } else if (sd == null) {
            content.addView(hero(Ui.WARN, "Step 3: Insert an SD card", "No SD card found. Put one in, then check again.", "Check again", this::refresh, null, null));
        } else {
            content.addView(hero(Ui.OK, "You're ready", "Pick what you want to do below. Nothing is changed until you confirm.", null, null, null, null));
        }

        content.addView(section("What do you want to do?"));
        content.addView(goal(R.drawable.ic_apps, "Free up space", "See which games use the most space and move them to the SD card.", null, v -> { tab = GAMES; render(); }));
        content.addView(goal(R.drawable.ic_download, "Install a game onto the SD card", "Pick a downloaded APK file and choose where it goes.", null, v -> { tab = INSTALL; render(); }));
        content.addView(goal(R.drawable.ic_sd, "Get my SD card ready", appVolume() != null ? "Done: whole games can live on your card." : "Learn the two ways to use your card for games.",
                appVolume() != null ? "DONE" : null, v -> { tab = SDCARD; render(); }));

        LinearLayout m = ui.card();
        StatFs in = new StatFs(Environment.getDataDirectory().getPath());
        long inTot = in.getTotalBytes(), inFree = in.getAvailableBytes();
        meter(m, "INTERNAL STORAGE", size(inFree / 1024) + " free of " + size(inTot / 1024), 1f - inFree / (float) inTot, inFree < inTot * 0.15 ? Ui.WARN : Ui.ACCENT);
        if (sd != null) {
            StatFs sf = new StatFs(sd.getPath());
            meter(m, appVolume() != null ? "SD CARD: FILES PART" : "SD CARD", size(sf.getAvailableBytes() / 1024) + " free of " + size(sf.getTotalBytes() / 1024),
                    1f - sf.getAvailableBytes() / (float) sf.getTotalBytes(), Ui.ACCENT);
        }
        String[] av = appVolume();
        if (av != null) meter(m, "SD CARD: GAME PART", size(num(av[4])) + " free of " + size(num(av[3])), 1f - num(av[4]) / (float) Math.max(1, num(av[3])), Ui.ACCENT);
        if (sd == null) m.addView(Ui.margin(ui.text("No SD card found", 14, Ui.DIM, false), 0, ui.dp(12), 0, 0));
        content.addView(Ui.margin(m, 0, 0, 0, ui.dp(16)));
    }

    // ---------- Games ----------

    private static final class Game {
        String pkg, name, loc = "internal";
        long appKb, dataKb;
        boolean fixed;   // installed so Android cannot move it
        final List<String> dataRels = new ArrayList<>(), linkedRels = new ArrayList<>();
        long internalKb() { return (loc.equals("internal") ? appKb : 0) + dataKb; }
    }

    private List<Game> buildGames() {
        Map<String, Game> m = new HashMap<>();
        for (String[] a : appRows) {
            Game g = new Game();
            g.pkg = a[0];
            g.loc = a[1];
            g.appKb = num(a[2]);
            g.fixed = a[3].equals("fixed");
            g.name = label("Android/data/" + a[0]);
            m.put(g.pkg, g);
        }
        for (String[] r : offloadRows) {
            Game g = m.get(r[1].substring(r[1].lastIndexOf('/') + 1));
            if (g != null && !r[1].startsWith("private/")) { g.dataKb += num(r[2]); g.dataRels.add(r[1]); }
        }
        for (String[] l : links) {
            if (!l[0].startsWith("Android/data/") && !l[0].startsWith("Android/obb/")) continue;
            Game g = m.get(l[0].substring(l[0].lastIndexOf('/') + 1));
            if (g != null) g.linkedRels.add(l[0]);
        }
        List<Game> out = new ArrayList<>(m.values());
        Collections.sort(out, (x, y) -> x.internalKb() != y.internalKb() ? Long.compare(y.internalKb(), x.internalKb()) : x.name.compareToIgnoreCase(y.name));
        return out;
    }

    private void renderGames() {
        header("Games and apps", "Biggest on internal storage first. Tap one to move it.");
        if (!runnerNeeded()) return;
        if (appRows == null || offloadRows == null) {
            LinearLayout scanning = ui.card();
            scanning.addView(ui.text("Looking at your games... this can take a minute.", 14, Ui.DIM, false));
            content.addView(scanning);
            if (!busy) { if (appRows == null) scanApps(); else scan(); }
            return;
        }
        List<Game> games = buildGames();
        long total = 0;
        for (Game g : games) total += g.internalKb();
        LinearLayout sum = ui.card();
        sum.addView(ui.text(size(total) + " of games and their data is on internal storage", 15, Ui.TEXT, true));
        sum.addView(Ui.margin(ui.text(appVolume() != null ? "Your SD card is ready for whole games." : "Tip: to move whole games, get your SD card ready in the SD card tab. You can still move just their data now.", 13, Ui.DIM, false), 0, ui.dp(4), 0, 0));
        content.addView(Ui.margin(sum, 0, 0, 0, ui.dp(16)));

        for (final Game g : games) {
            long internal = g.internalKb();
            boolean small = internal < 20 * 1024;
            View right;
            if (small) {
                right = ui.tag(g.loc.equals("internal") && g.linkedRels.isEmpty() ? "SMALL" : "ON SD CARD", g.loc.equals("internal") && g.linkedRels.isEmpty() ? Ui.DIM : Ui.OK);
            } else {
                LinearLayout r = new LinearLayout(this);
                r.setOrientation(LinearLayout.VERTICAL);
                r.setGravity(Gravity.END);
                r.addView(ui.text(size(internal), 16, Ui.TEXT, true));
                r.addView(ui.text("on internal", 11, Ui.DIM, false));
                right = r;
            }
            StringBuilder sb = new StringBuilder("Game " + size(g.appKb) + (g.loc.equals("internal") ? " on internal" : " on SD card") + (g.fixed ? " (can't be moved)" : ""));
            if (g.dataKb > 0) sb.append("  |  Extra data ").append(size(g.dataKb)).append(" on internal");
            if (!g.linkedRels.isEmpty()) sb.append("  |  Extra data on SD card");
            content.addView(entryCard("", g.name, right, ui.text(sb.toString(), 12, Ui.DIM, false), v -> gameChoices(g), appIcon("Android/data/" + g.pkg)));
        }
    }

    private void gameChoices(final Game g) {
        final String[] av = appVolume();
        List<Object[]> o = new ArrayList<>();
        boolean best = true;
        if (g.loc.equals("internal") && g.fixed) {
            o.add(new Object[]{"This game can't be moved to the SD card", "It was installed in a way Android can't move (usually from the Play Store). To put it on the card, uninstall it and install it again from an APK file in the Install tab.",
                    (Runnable) () -> toast("Reinstall it from an APK to use the SD card")});
        } else if (g.loc.equals("internal")) {
            if (av != null) {
                o.add(new Object[]{"Move the whole game to the SD card", "Moves the game and its files (" + size(g.appKb) + "). Nothing to remember afterwards. Big games take a while.",
                        (Runnable) () -> moveDialog(g.pkg, g.name, g.loc, g.appKb), "BEST"});
                best = false;
            } else {
                o.add(new Object[]{"Move the whole game (card not ready)", "Whole games need your SD card prepared first. Tap to see how.",
                        (Runnable) () -> { tab = SDCARD; render(); }});
            }
        } else {
            o.add(new Object[]{"Bring the game back to internal storage", "Moves it back from the SD card.",
                    (Runnable) () -> moveDialog(g.pkg, g.name, g.loc, g.appKb)});
        }
        if (g.dataKb > 0) {
            o.add(new Object[]{"Move only its extra data to the SD card", "Keeps the game on internal storage but moves its big data folders (" + size(g.dataKb)
                    + "). Works without erasing your card. After every restart you must tap one script.",
                    (Runnable) () -> confirm("Move " + g.name + "'s data to the SD card?",
                            size(g.dataKb) + " will be copied to the SD card, checked, then deleted from internal storage. The game is closed first.\n\n"
                                    + "This can take many minutes. Keep the screen on.\n\nAfter EVERY restart run entrypoint.sh again before opening this game, or it starts with empty data.",
                            "Move", false, () -> exec("Move data: " + g.name, joinLink("add", g.dataRels), 21600, () -> refresh(true))),
                    best ? "BEST" : null});
        }
        if (!g.linkedRels.isEmpty()) {
            o.add(new Object[]{"Bring its extra data back to internal", "Copies the data back from the SD card and disconnects it.",
                    (Runnable) () -> confirm("Bring " + g.name + "'s data back?", "Copies the data back to internal storage. You need enough free space for it.", "Bring back", false,
                            () -> exec("Restore data: " + g.name, joinLink("restore", g.linkedRels), 21600, () -> refresh(true)))});
        }
        if (o.isEmpty()) { toast("Nothing to move for " + g.name); return; }
        choices(g.name, "What do you want to do?", o);
    }

    private String joinLink(String verb, List<String> rels) {
        StringBuilder sb = new StringBuilder();
        for (String r : rels) sb.append(LINK).append(verb).append(" '").append(r).append("'\n");
        return sb.toString();
    }

    // ---------- Install ----------

    private void renderInstall() {
        header("Install a game", "Put a downloaded APK file where you want it");
        if (!runnerNeeded()) return;
        if (appVolume() == null) {
            LinearLayout need = ui.card();
            need.addView(ui.text("Want to install onto the SD card?", 15, Ui.TEXT, true));
            need.addView(Ui.margin(ui.text("Get your SD card ready first. Without that, games install on internal storage.", 13, Ui.DIM, false), 0, ui.dp(4), 0, ui.dp(12)));
            need.addView(ui.button("Get my SD card ready", Ui.SECONDARY, v -> { tab = SDCARD; render(); }));
            content.addView(Ui.margin(need, 0, 0, 0, ui.dp(16)));
        }
        if (appRows == null) {
            LinearLayout scanning = ui.card();
            scanning.addView(ui.text("Reading installed apps...", 14, Ui.DIM, false));
            content.addView(scanning);
            if (!busy) scanApps();
            return;
        }
        content.addView(section("Step 1: pick the APK file"));
        content.addView(Ui.margin(ui.text("Downloaded games are usually in your Download folder. Only single .apk files work; .xapk and .apks bundles do not.", 13, Ui.DIM, false), 0, 0, 0, ui.dp(12)));
        if (apkFiles == null) {
            content.addView(ui.button("Find my APK files", Ui.PRIMARY, v -> scanApks()));
        } else if (apkFiles.isEmpty()) {
            content.addView(Ui.margin(ui.text("No .apk files found in Download or at the top of your storage.", 13, Ui.DIM, false), 0, 0, 0, ui.dp(12)));
            content.addView(ui.button("Look again", Ui.SECONDARY, v -> scanApks()));
        } else {
            content.addView(Ui.margin(ui.button("Look again", Ui.SECONDARY, v -> scanApks()), 0, 0, 0, ui.dp(12)));
            content.addView(Ui.margin(ui.text("Step 2: tap a file, then choose where it goes", 13, Ui.DIM, true), 0, 0, 0, ui.dp(10)));
            for (File f : apkFiles) {
                final PackageInfo pi = apkInfo.get(f.getPath());
                final String name = String.valueOf(pi.applicationInfo.loadLabel(getPackageManager()));
                final String cur = appLocation(pi.packageName);
                content.addView(entryCard(f.getPath().replace("/storage/emulated/0/", ""), name,
                        ui.tag(cur == null ? "NOT INSTALLED" : "UPDATE", cur == null ? Ui.OK : Ui.WARN), null, v -> installDialog(f, pi, name, cur),
                        pi.applicationInfo.loadIcon(getPackageManager())));
            }
        }
    }

    // ---------- SD card ----------

    private void renderSdCard() {
        header("SD card", "Two ways to use it for games");
        final String[] av = appVolume();
        File sd = sdRoot();
        if (av != null) {
            LinearLayout st = ui.card();
            st.addView(ui.text("Your SD card is ready", 16, Ui.TEXT, true));
            st.addView(Ui.margin(ui.text("It is split in two. Whole games can live in the game part and keep working after a restart, with nothing to tap.", 13, Ui.DIM, false), 0, ui.dp(4), 0, 0));
            meter(st, "GAME PART", size(num(av[4])) + " free of " + size(num(av[3])), 1f - num(av[4]) / (float) Math.max(1, num(av[3])), Ui.ACCENT);
            for (String[] v : vols) {
                if (!v[0].equals("public")) continue;
                meter(st, "FILES PART (ROMs, photos, a PC can read it)", size(num(v[4])) + " free of " + size(num(v[3])), 1f - num(v[4]) / (float) Math.max(1, num(v[3])), Ui.ACCENT);
            }
            LinearLayout b = row();
            b.addView(ui.button("Move games", Ui.PRIMARY, v -> { tab = GAMES; render(); }));
            b.addView(Ui.margin(ui.button("Install a game", Ui.SECONDARY, v -> { tab = INSTALL; render(); }), ui.dp(8), 0, 0, 0));
            st.addView(Ui.margin(ui.hscroll(b), 0, ui.dp(14), 0, 0));
            content.addView(Ui.margin(st, 0, 0, 0, ui.dp(12)));
            LinearLayout know = ui.card();
            know.addView(ui.text("Good to know", 15, Ui.TEXT, true));
            know.addView(Ui.margin(ui.text("If you take the card out, games on its game part stop working until it is back. "
                    + "That part is locked to this device, so a PC or another device cannot read it. "
                    + "Big games load at SD card speed, which can be slower than internal storage. "
                    + "To undo all this you have to erase the card.", 13, Ui.DIM, false), 0, ui.dp(6), 0, 0));
            content.addView(know);
            return;
        }
        if (sd == null && disks.isEmpty()) {
            LinearLayout none = ui.card();
            none.addView(ui.text("No SD card found", 16, Ui.TEXT, true));
            none.addView(Ui.margin(ui.text("Put an SD card in your Retroid, then come back.", 13, Ui.DIM, false), 0, ui.dp(4), 0, ui.dp(12)));
            none.addView(ui.button("Check again", Ui.SECONDARY, v -> refresh()));
            content.addView(none);
            return;
        }

        content.addView(Ui.margin(ui.text("Not sure which to pick? If your card already has ROMs or files you want to keep, choose Way 1. "
                + "If the card is new or empty and you want the simplest result, choose Way 2.", 13, Ui.DIM, false), 0, 0, 0, ui.dp(12)));

        LinearLayout one = ui.card();
        one.addView(ui.text("Way 1: Move a game's data", 16, Ui.TEXT, true));
        one.addView(Ui.margin(ui.text("Keeps your card as it is. The big data of a game moves to the card and the game still works as normal.\n\n"
                + "Good: nothing is erased, a PC can still read the card.\nTrade-off: after every restart you tap one script, "
                + "otherwise moved games start empty.", 13, Ui.DIM, false), 0, ui.dp(6), 0, ui.dp(12)));
        one.addView(ui.button("Choose games to move", Ui.PRIMARY, v -> { tab = GAMES; render(); }));
        content.addView(Ui.margin(one, 0, 0, 0, ui.dp(12)));

        LinearLayout two = ui.card();
        two.addView(ui.text("Way 2: Use the card like extra internal storage", 16, Ui.TEXT, true));
        two.addView(Ui.margin(ui.text("Splits the card in two: a normal part for ROMs and files, and a locked part where whole games are installed.\n\n"
                + "Good: nothing to tap after a restart, and you can install games straight onto the card.\n"
                + "Trade-off: this ERASES the whole card. The game part only works in this device, and games load at SD card speed.", 13, Ui.DIM, false), 0, ui.dp(6), 0, ui.dp(12)));
        if (disks.isEmpty()) two.addView(ui.text("Your card was not detected as splittable. Remove and reinsert it, then check again.", 13, Ui.WARN, false));
        else two.addView(ui.button("Prepare my SD card (erases it)", Ui.DANGER, v -> partitionDialog()));
        content.addView(two);
    }

    private String appLocation(String pkg) {
        if (appRows != null) for (String[] a : appRows) if (a[0].equals(pkg)) return a[1];
        return null;
    }

    private void scanApps() {
        busy = true;
        setBusy(true);
        ex.execute(() -> {
            List<String[]> rows = new ArrayList<>();
            for (String l : Bridge.run(STORE + "apps", 120, null).out.split("\n")) {
                String[] p = l.trim().split("\\|");
                if (p.length >= 4 && p[0].equals("APP") && p[1].matches("[A-Za-z0-9._]+")) rows.add(new String[]{p[1], p[2], p[3], p.length > 4 ? p[4] : ""});
            }
            Collections.sort(rows, (a, c) -> Long.compare(num(c[2]), num(a[2])));
            ui(() -> {
                busy = false;
                setBusy(false);
                appRows = rows;
                if (tab == GAMES || tab == INSTALL) render();
            });
        });
    }

    /** Looks for .apk files in the storage roots, Download and Downloads (one level of subfolders). */
    private void scanApks() {
        List<File> dirs = new ArrayList<>();
        List<File> roots = new ArrayList<>();
        roots.add(new File("/storage/emulated/0"));
        File[] vs = new File("/storage").listFiles();
        if (vs != null) for (File v : vs) if (!v.getName().equals("emulated") && !v.getName().equals("self")) roots.add(v);
        for (File r : roots) {
            dirs.add(r);
            for (String d : new String[]{"Download", "Downloads"}) {
                File dl = new File(r, d);
                dirs.add(dl);
                File[] subs = dl.listFiles(File::isDirectory);
                if (subs != null) dirs.addAll(Arrays.asList(subs));
            }
        }
        List<File> found = new ArrayList<>();
        apkInfo.clear();
        for (File d : dirs) {
            File[] fs = d.listFiles(f -> f.isFile() && f.getName().toLowerCase().endsWith(".apk"));
            if (fs == null) continue;
            for (File f : fs) {
                PackageInfo pi = getPackageManager().getPackageArchiveInfo(f.getPath(), 0);
                if (pi == null || pi.applicationInfo == null || pi.packageName.equals(getPackageName())) continue;
                pi.applicationInfo.sourceDir = pi.applicationInfo.publicSourceDir = f.getPath();
                apkInfo.put(f.getPath(), pi);
                found.add(f);
            }
        }
        apkFiles = found;
        render();
    }

    private void installDialog(File f, PackageInfo pi, String name, String cur) {
        if (f.getPath().indexOf('\'') >= 0 || f.getPath().indexOf('\n') >= 0) { toast("The file name has a quote in it; rename it first"); return; }
        final String[] av = appVolume();
        final String info = name + " " + pi.versionName + ", " + size(f.length() / 1024);
        if (cur != null) {
            // An installed app is updated where it already lives.
            confirm("Update " + name + "?", info + "\n\nThe update stays on " + where(cur).toLowerCase() + ".", "Update", false,
                    () -> runInstall(name, cur, f));
            return;
        }
        if (av == null) {
            confirm("Install " + name + "?", info + "\n\nIt will be installed on internal storage. Set up the SD card above to install to it.", "Install", false,
                    () -> runInstall(name, "internal", f));
            return;
        }
        final String[] targets = {"internal", av[1]};
        final String[] labels = {"Internal storage", "SD card (" + size(num(av[4])) + " free)"};
        AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Install " + name + " to")
                .setItems(labels, (dlg, i) -> runInstall(name, targets[i], f))
                .setNegativeButton("Cancel", null).create();
        d.show();
        d.getWindow().setBackgroundDrawable(ui.shape(Ui.SURFACE, 20, Ui.STROKE, 1));
        d.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Ui.DIM);
    }

    private void runInstall(String name, String target, File f) {
        exec("Install " + name, STORE + "install " + target + " '" + f.getPath() + "'", 21600, () -> { appRows = null; refresh(false); });
    }

    private void moveDialog(String pkg, String name, String loc, long kb) {
        final String[] av = appVolume();
        final boolean toSd = loc.equals("internal");
        if (toSd && av == null) { toast("Set up the SD card for apps first"); return; }
        final String target = toSd ? av[1] : "internal";
        confirm((toSd ? "Move " + name + " to the SD card?" : "Move " + name + " to internal storage?"),
                "The app and its saved data (" + size(kb) + " of app files) are copied, then removed from the old place. "
                        + "The app is closed first. Large games can take many minutes at SD card speed; keep the screen on."
                        + (toSd ? "\n\nSome apps refuse to move. Android will say so and nothing changes." : ""),
                "Move", false, () -> exec("Move " + name, STORE + "move " + pkg + " " + target, 21600, () -> { appRows = null; refresh(false); }));
    }

    private void partitionDialog() {
        final String[] labels = {"Mostly games: 25% for files, 75% for games", "Half and half (good for most people)", "Mostly files: 75% for files, 25% for games", "Choose my own split..."};
        final int[] pct = {25, 50, 75};
        AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("How should the card be split?")
                .setItems(labels, (dlg, i) -> { if (i < pct.length) confirmSplit(pct[i]); else customSplit(); })
                .setNegativeButton("Cancel", null).create();
        d.show();
        d.getWindow().setBackgroundDrawable(ui.shape(Ui.SURFACE, 20, Ui.STROKE, 1));
        d.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Ui.DIM);
    }

    /** Slider from 10% to 90% (what `sm partition mixed` accepts) with the resulting sizes. */
    private void customSplit() {
        final long kb = disks.isEmpty() ? 0 : num(disks.get(0)[1]);
        final SeekBar bar = new SeekBar(this);
        bar.setMax(80);
        bar.setProgress(40);
        final TextView info = ui.text("", 15, Ui.TEXT, true);
        final Runnable show = () -> {
            int p = bar.getProgress() + 10;
            info.setText("Files part (ROMs, a PC can read it): " + p + "%" + (kb > 0 ? "  ~" + size(kb * p / 100) : "")
                    + "\nGame part (encrypted, for games): " + (100 - p) + "%" + (kb > 0 ? "  ~" + size(kb * (100 - p) / 100) : ""));
        };
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean user) { show.run(); }
            @Override public void onStartTrackingTouch(SeekBar b) { }
            @Override public void onStopTrackingTouch(SeekBar b) { }
        });
        show.run();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(ui.dp(24), ui.dp(8), ui.dp(24), 0);
        box.addView(info);
        bar.setProgressTintList(ColorStateList.valueOf(Ui.ACCENT));
        bar.setThumbTintList(ColorStateList.valueOf(Ui.ACCENT));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(Ui.DIM));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
        bp.topMargin = ui.dp(16);
        box.addView(bar, bp);
        AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Choose the split")
                .setView(box)
                .setPositiveButton("Next", (dlg, w) -> confirmSplit(bar.getProgress() + 10))
                .setNegativeButton("Cancel", null).create();
        d.show();
        d.getWindow().setBackgroundDrawable(ui.shape(Ui.SURFACE, 20, Ui.STROKE, 1));
        d.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Ui.DIM);
    }

    private void confirmSplit(int p) {
        if (!links.isEmpty()) {
            confirm("Move your linked folders back first",
                    "Some games still have data linked to the SD card, and that keeps the card busy so it cannot be split. "
                            + "Open More > Moved data and tap Restore to internal on each one, then try again.",
                    "OK", false, () -> { });
            return;
        }
        confirm("Erase the SD card?",
                "Everything on the SD card is deleted, including ROMs, and any links to it stop working. "
                        + "The card is split " + p + "% files / " + (100 - p) + "% games.\n\n"
                        + "The game part is encrypted and tied to this device: a card reader or another device cannot read it. "
                        + "To undo this later you must erase the card again.\n\n"
                        + "Android stops the helper while it does this. That is normal: afterwards start it again (Home shows how).",
                "Erase and split", true, () -> exec("Set up SD card", STORE + "partition " + p, 120, () -> {
                    toast("Done. Start the helper again to see your card.");
                    refresh(true);
                }));
    }

    // ---------- folder picker ----------

    private void renderBrowser() {
        final String cur = browse;
        final boolean atRoot = cur.isEmpty();
        File dir = new File("/storage/emulated/0/" + cur);
        String[] kids = dir.list();
        int n = kids == null ? 0 : kids.length;

        LinearLayout where = ui.card();
        where.addView(ui.text("Current folder", 12, Ui.DIM, true));
        where.addView(Ui.margin(ui.mono("/sdcard/" + cur, 14, Ui.TEXT), 0, ui.dp(4), 0, 0));
        if (!atRoot) {
            where.addView(Ui.margin(ui.text(n == 0 ? "Empty: it will just be linked to the SD card."
                    : n + " items inside. They are copied to the SD card, verified, then removed from internal storage.", 13, Ui.DIM, false), 0, ui.dp(6), 0, 0));
        }
        LinearLayout actions = row();
        if (!atRoot) {
            actions.addView(ui.button("Link this folder", Ui.PRIMARY, v -> linkFolder(cur)));
            final String parent = cur.contains("/") ? cur.substring(0, cur.lastIndexOf('/')) : "";
            actions.addView(Ui.margin(ui.button("Up", Ui.SECONDARY, v -> { browse = parent; render(); }), ui.dp(8), 0, 0, 0));
        }
        actions.addView(Ui.margin(ui.button("Cancel", Ui.SECONDARY, v -> { browse = null; render(); }), atRoot ? 0 : ui.dp(8), 0, 0, 0));
        where.addView(Ui.margin(ui.hscroll(actions), 0, ui.dp(12), 0, 0));
        content.addView(Ui.margin(where, 0, 0, 0, ui.dp(12)));

        File[] subs = dir.listFiles(f -> f.isDirectory() && !(atRoot && f.getName().equals("Android")));
        if (subs == null || subs.length == 0) {
            content.addView(ui.text("No subfolders here.", 14, Ui.DIM, false));
            return;
        }
        Arrays.sort(subs, (x, y) -> x.getName().compareToIgnoreCase(y.getName()));
        for (File f : subs) {
            String[] inside = f.list();
            final String child = atRoot ? f.getName() : cur + "/" + f.getName();
            content.addView(entryCard(child, f.getName(), ui.text((inside == null ? 0 : inside.length) + ((inside != null && inside.length == 1) ? " item" : " items"), 13, Ui.DIM, false), null,
                    v -> { browse = child; render(); }));
        }
    }

    private void linkFolder(String rel) {
        String err = folderError(rel);
        if (err != null) { toast(err); return; }
        String[] kids = new File("/storage/emulated/0/" + rel).list();
        boolean empty = kids == null || kids.length == 0;
        confirm("Link " + rel + " to the SD card?",
                empty ? "The folder is empty, so it is simply linked. Anything saved there later goes to the SD card."
                        : kids.length + " items will be copied to the SD card, verified, then deleted from internal storage. "
                                + "Close any app using this folder first. This can take many minutes.",
                "Link", false, () -> { browse = null; exec("Link " + rel, LINK + "add '" + rel + "'", 21600, () -> refresh(true)); });
    }

    private String folderError(String rel) {
        if (rel.isEmpty()) return "Pick a folder inside /sdcard";
        if (rel.equals("Android") || rel.startsWith("Android/")) return "Link app data from the game list, not from here";
        for (char ch : "':?*\"<>|\\\n".toCharArray())
            if (rel.indexOf(ch) >= 0) return "The folder name has a character the SD card or scripts can't handle: ' : ? * \" < > | \\";
        for (String[] l : links)
            if (rel.equals(l[0]) || rel.startsWith(l[0] + "/") || l[0].startsWith(rel + "/")) return "This overlaps an existing link: " + l[0];
        return null;
    }

    // ---------- Guide ----------

    private void renderGuide() {
        boolean granted = Environment.isExternalStorageManager();
        boolean scripts = new File(Bridge.BASE, "link.sh").exists();
        header("Setup help", "Checklist and what to do after a restart");

        LinearLayout status = ui.card();
        status.addView(ui.text("Status", 15, Ui.TEXT, true));
        status.addView(statusRow(granted, "All-files access", granted ? null : "Grant",
                v -> startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName())))));
        status.addView(statusRow(scripts, "Scripts installed on the device", scripts ? null : "Install", v -> { installScripts(); render(); }));
        status.addView(statusRow(runnerOn, "Helper is running (started with Run script as Root)", runnerOn ? null : "Recheck", v -> refresh()));
        boolean notif = Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
        status.addView(statusRow(notif, "Boot reminder notifications", notif ? null : "Allow",
                v -> startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()))));
        status.addView(statusRow(Reminder.linkedRels().isEmpty() || Reminder.appliedThisBoot(this), "entrypoint.sh or boot.sh run since boot", null, null));
        status.addView(statusRow(runnerOn && !"none".equals(env.get("sd")), "SD card mounted", null, null));
        status.addView(statusRow("Permissive".equals(env.get("selinux")), "SELinux Permissive (needed for ext4 image links)", null, null));
        status.addView(statusRow(runnerOn && mountedCount() == links.size(), "Links mounted: " + mountedCount() + " of " + links.size(), null, null));
        content.addView(Ui.margin(status, 0, 0, 0, ui.dp(12)));

        LinearLayout boot = ui.card();
        boot.addView(ui.text("After every boot", 15, Ui.TEXT, true));
        boot.addView(step(1, "Open Handheld Settings",
                ui.button("Open Handheld Settings", Ui.PRIMARY, v -> {
                    try {
                        startActivity(new Intent().setComponent(new ComponentName("com.rp.settings", "com.ro.settings.activity.MainSettingsActivity")));
                    } catch (Exception e) {
                        toast("Handheld Settings not found on this device");
                    }
                })));
        boot.addView(step(2, "Advanced > Run script as Root", null));
        boot.addView(step(3, "Pick /sdcard/retroid-sd-link/entrypoint.sh\nThis re-links everything and starts the runner this app needs.", null));
        boot.addView(step(4, "Come back, check Links, run Verify all", null));
        content.addView(Ui.margin(boot, 0, 0, 0, ui.dp(12)));

        LinearLayout tip = ui.card();
        tip.setBackground(ui.shape(Ui.ACCENT_DIM, 16, Ui.ACCENT, 1));
        tip.addView(ui.text("Link before you play", 14, Ui.TEXT, true));
        tip.addView(Ui.margin(ui.text("Open a game before linking and it may re-download gigabytes into internal storage. "
                + "No app needed day to day? Tap boot.sh instead: it re-links and exits, leaving no runner behind.", 13, Ui.TEXT, false), 0, ui.dp(4), 0, 0));
        content.addView(Ui.margin(tip, 0, 0, 0, ui.dp(12)));

        LinearLayout safety = ui.card();
        safety.addView(ui.text("Safety", 15, Ui.TEXT, true));
        safety.addView(Ui.margin(ui.text("While the runner is on, anything that can write its command file gets root. Stop it when you are done managing links.", 13, Ui.DIM, false), 0, ui.dp(4), 0, ui.dp(12)));
        safety.addView(ui.button("Stop runner", Ui.DANGER, v -> confirm("Stop the root runner?",
                "You will need to tap entrypoint.sh again to manage links. Linked folders stay mounted until reboot.", "Stop", true, () -> {
                    try {
                        new File(Bridge.BASE, "stop").createNewFile();
                    } catch (IOException e) {
                        toast("Could not write stop file: " + e.getMessage());
                    }
                    runnerOn = false;
                    render();
                })));
        content.addView(safety);
    }

    private View statusRow(boolean ok, String text, String action, View.OnClickListener l) {
        LinearLayout r = row();
        r.setPadding(0, ui.dp(10), 0, 0);
        LinearLayout dot = new LinearLayout(this);
        dot.setGravity(Gravity.CENTER);
        dot.setBackground(ui.shape(ok ? Ui.OK : Ui.WARN, 14, 0, 0));
        if (ok) dot.addView(ui.icon(R.drawable.ic_check, Ui.BG, 16));
        else dot.addView(ui.text("!", 14, Ui.BG, true));
        r.addView(dot, Ui.lp(ui.dp(28), ui.dp(28)));
        r.addView(ui.text(text, 14, Ui.TEXT, false), Ui.margin(new LinearLayout.LayoutParams(0, -2, 1), ui.dp(12), 0, ui.dp(8), 0));
        if (action != null) r.addView(ui.button(action, Ui.SECONDARY, l));
        return r;
    }

    private View step(int n, String text, View action) {
        LinearLayout r = new LinearLayout(this);
        r.setPadding(0, ui.dp(12), 0, 0);
        TextView num = ui.text(String.valueOf(n), 13, Ui.ACCENT, true);
        num.setGravity(Gravity.CENTER);
        num.setBackground(ui.shape(Ui.ACCENT_DIM, 14, 0, 0));
        r.addView(num, Ui.lp(ui.dp(28), ui.dp(28)));
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.addView(ui.text(text, 14, Ui.TEXT, false));
        if (action != null) body.addView(Ui.margin(action, 0, ui.dp(8), 0, 0));
        r.addView(body, Ui.margin(new LinearLayout.LayoutParams(0, -2, 1), ui.dp(12), ui.dp(4), 0, 0));
        return r;
    }

    // ---------- Battery & Perf ----------

    private void renderBattery() {
        header("Battery & Perf", "Save power and speed things up");
        if (!runnerNeeded()) return;
        content.addView(Ui.margin(sleepSaverCard(), 0, 0, 0, ui.dp(12)));

        LinearLayout sw = ui.card();
        sw.addView(ui.text("Power settings", 15, Ui.TEXT, true));
        boolean doze = "1".equals(tune.get("doze"));
        sw.addView(toggleRow("Deep sleep when idle (Doze)",
                "Recommended on. Lets Android sleep deeply when the device is idle and unplugged. Background downloads and alarms can be delayed. Put back on after every boot tap.",
                doze, v -> { ssSet("doze", doze ? "0" : "1"); setTune("doze", !doze); }));
        boolean wake = "1".equals(tune.get("wifi_wakeup"));
        sw.addView(toggleRow("Turn Wi-Fi on near saved networks",
                "Recommended off. Android switches Wi-Fi back on by itself, which undoes the sleep saver and keeps scanning.",
                wake, v -> setTune("wifi_wakeup", !wake)));
        boolean prompt = "1".equals(tune.get("wifi_prompt"));
        sw.addView(toggleRow("Open Wi-Fi notifications",
                "Recommended off. Stops the background search for open networks. A small saving.",
                prompt, v -> setTune("wifi_prompt", !prompt)));
        content.addView(Ui.margin(sw, 0, 0, 0, ui.dp(12)));

        LinearLayout apps = ui.card();
        apps.addView(ui.text("Apps", 15, Ui.TEXT, true));
        apps.addView(Ui.margin(ui.text("Stop chosen apps from running in the background. They still work when you open them, but sync and notifications from them stop.", 13, Ui.DIM, false), 0, ui.dp(4), 0, 0));
        apps.addView(Ui.margin(ui.button("Choose apps to block in the background", Ui.SECONDARY, v -> blockAppsDialog()), 0, ui.dp(10), 0, 0));
        apps.addView(Ui.margin(ui.text("Pre-compile a game so it starts faster. It uses some storage and can take a minute or more.", 13, Ui.DIM, false), 0, ui.dp(16), 0, 0));
        apps.addView(Ui.margin(ui.button("Speed up an app's launch", Ui.SECONDARY, v -> compileDialog()), 0, ui.dp(10), 0, 0));
        content.addView(apps);
    }

    private View toggleRow(String title, String desc, boolean on, View.OnClickListener l) {
        LinearLayout r = new LinearLayout(this);
        r.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        r.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.addView(ui.text(title, 14, Ui.TEXT, true));
        t.addView(Ui.margin(ui.text(desc, 12, Ui.DIM, false), 0, ui.dp(2), 0, 0));
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        r.addView(ui.button(on ? "On" : "Off", on ? Ui.PRIMARY : Ui.SECONDARY, l), Ui.margin(Ui.lp(ui.dp(84), -2), ui.dp(12), 0, 0, 0));
        return Ui.margin(r, 0, ui.dp(12), 0, 0);
    }

    private void setTune(String key, boolean on) {
        exec("Battery setting", TUNE + "set " + key + " " + (on ? 1 : 0), 30, () -> refresh());
    }

    private String appName(String pkg) { return label("Android/data/" + pkg); }

    /** Third-party apps as {pkg, name, state} from tune.sh bgstate, sorted by name. */
    private void loadApps(java.util.function.Consumer<List<String[]>> done) {
        setBusy(true);
        ex.execute(() -> {
            List<String[]> rows = new ArrayList<>();
            for (String l : Bridge.run(TUNE + "bgstate", 90, null).out.split("\n")) {
                String[] p = l.trim().split("\\|");
                if (p.length == 3 && p[0].equals("BG")) rows.add(new String[]{p[1], appName(p[1]), p[2]});
            }
            rows.sort((a, b) -> a[1].compareToIgnoreCase(b[1]));
            ui(() -> {
                if (!busy) setBusy(false);
                if (rows.isEmpty()) toast("No apps found. Is the helper running?");
                else done.accept(rows);
            });
        });
    }

    private void blockAppsDialog() {
        loadApps(rows -> {
            final String[] names = new String[rows.size()];
            final boolean[] on = new boolean[rows.size()], was = new boolean[rows.size()];
            for (int i = 0; i < names.length; i++) { names[i] = rows.get(i)[1]; on[i] = was[i] = rows.get(i)[2].equals("ignore"); }
            AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                    .setTitle("Block in the background (ticked = blocked)")
                    .setMultiChoiceItems(names, on, (dlg, i, c) -> on[i] = c)
                    .setPositiveButton("Apply", (dlg, w) -> {
                        StringBuilder sb = new StringBuilder();
                        for (int i = 0; i < on.length; i++)
                            if (on[i] != was[i]) sb.append(TUNE).append("bg ").append(rows.get(i)[0]).append(on[i] ? " block; " : " allow; ");
                        if (sb.length() == 0) toast("Nothing changed");
                        else exec("Background apps", sb.toString(), 120, null);
                    })
                    .setNegativeButton("Cancel", null).create();
            d.show();
            d.getWindow().setBackgroundDrawable(ui.shape(Ui.SURFACE, 20, Ui.STROKE, 1));
            d.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Ui.DIM);
        });
    }

    private void compileDialog() {
        loadApps(rows -> {
            final String[] names = new String[rows.size()];
            for (int i = 0; i < names.length; i++) names[i] = rows.get(i)[1];
            AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                    .setTitle("Speed up which app?")
                    .setItems(names, (dlg, i) -> exec("Optimize " + names[i], TUNE + "compile " + rows.get(i)[0], 900, null))
                    .setNegativeButton("Cancel", null).create();
            d.show();
            d.getWindow().setBackgroundDrawable(ui.shape(Ui.SURFACE, 20, Ui.STROKE, 1));
            d.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Ui.DIM);
        });
    }

    private LinearLayout sleepSaverCard() {
        boolean ssOn = "1".equals(ssGet("enabled", "0"));
        String ssDelay = ssGet("delay", "10");
        boolean ssBt = !"0".equals(ssGet("bluetooth", "1"));
        LinearLayout save = ui.card();
        save.addView(ui.text("Save battery while asleep", 15, Ui.TEXT, true));
        save.addView(Ui.margin(ui.text("When the screen has been off for a while, Wi-Fi and Bluetooth turn off. They turn back on when you wake the device. "
                + "Downloads and notifications wait while it sleeps. Nothing happens while charging or playing audio. "
                + "It starts with entrypoint.sh after every boot.", 13, Ui.DIM, false), 0, ui.dp(4), 0, 0));
        LinearLayout sr = row();
        sr.addView(ui.button(ssOn ? "On (tap to turn off)" : "Turn on", ssOn ? Ui.SECONDARY : Ui.PRIMARY, v -> { ssSet("enabled", ssOn ? "0" : "1"); render(); }));
        sr.addView(Ui.margin(ui.button(ssBt ? "Bluetooth too: yes" : "Bluetooth too: no", Ui.SECONDARY, v -> { ssSet("bluetooth", ssBt ? "0" : "1"); render(); }), ui.dp(8), 0, 0, 0));
        save.addView(Ui.margin(ui.hscroll(sr), 0, ui.dp(10), 0, 0));
        save.addView(Ui.margin(ui.text("Turn off after the screen has been off for", 12, Ui.DIM, true), 0, ui.dp(10), 0, 0));
        LinearLayout dr = row();
        for (String m : new String[]{"5", "10", "20", "30"})
            dr.addView(Ui.margin(ui.button(m + " min", m.equals(ssDelay) ? Ui.PRIMARY : Ui.SECONDARY, v -> { ssSet("delay", m); render(); }), 0, 0, ui.dp(8), 0));
        save.addView(Ui.margin(ui.hscroll(dr), 0, ui.dp(6), 0, 0));
        return save;
    }

    // ---------- helpers ----------

    private boolean runnerNeeded() {
        if (runnerOn) return true;
        LinearLayout card = ui.card();
        card.addView(ui.text("The helper is not running", 16, Ui.TEXT, true));
        card.addView(Ui.margin(ui.text("This app needs its helper to move big files. Start it from Home: it takes about 30 seconds.", 13, Ui.DIM, false), 0, ui.dp(4), 0, ui.dp(14)));
        card.addView(ui.button("Show me how", Ui.PRIMARY, v -> { tab = HOME; render(); }));
        content.addView(card);
        return false;
    }

    private void setBusy(boolean on) {
        progress.setIndeterminate(true);   // back to the spinner look until a PROGRESS line arrives
        progress.setVisibility(on ? View.VISIBLE : View.INVISIBLE);
    }

    /** Runs a root command, streaming its output into the console card. */
    private void exec(String title, String cmd, int timeoutSec, Runnable after) {
        if (busy) { toast("Another operation is running"); return; }
        busy = true;
        setBusy(true);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);   // a screen-off must not interrupt a long copy
        consoleCard.setVisibility(View.VISIBLE);
        console.setVisibility(View.VISIBLE);
        runTitle = title;
        consoleTitle.setText("Output - " + title + " (running)");
        console.setText("");
        ex.execute(() -> {
            Bridge.Result r = Bridge.run(cmd, timeoutSec, s -> ui(() -> showOutput(s)));
            ui(() -> {
                busy = false;
                setBusy(false);
                getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                consoleTitle.setText("Output - " + title + (r.timedOut ? " (timed out)" : r.code == 0 ? " (done)" : " (failed, exit " + r.code + ")"));
                showOutput(r.out + (r.timedOut ? "\nNo answer from the helper. If you just split the SD card this is normal: start the helper again. Otherwise check that it is running." : ""));
                if (after != null) after.run();
            });
        });
    }

    private void showOutput(String s) {
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder();
        long done = -1, total = 0;
        for (String line : s.split("\n", -1)) {
            if (line.startsWith("PROGRESS|")) {   // PROGRESS|<done kb>|<total kb> from link.sh / storage.sh
                String[] p = line.trim().split("\\|");
                if (p.length == 3) { done = num(p[1]); total = num(p[2]); }
                continue;
            }
            int start = sb.length();
            sb.append(line).append('\n');
            int c = line.startsWith("OK") ? Ui.OK : line.startsWith("FAIL") || line.contains("ERROR") ? Ui.BAD : 0;
            if (c != 0) sb.setSpan(new android.text.style.ForegroundColorSpan(c), start, sb.length(), 0);
        }
        console.setText(sb);
        if (busy && done >= 0 && total > 0) {
            int pct = (int) Math.min(100, done * 100 / total);
            progress.setIndeterminate(false);
            progress.setMax(100);
            progress.setProgress(pct);
            consoleTitle.setText("Output - " + runTitle + " (running) - " + pct + "%  " + size(done) + " of " + size(total));
        }
    }

    private void confirm(String title, String msg, String ok, boolean danger, Runnable action) {
        AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle(title).setMessage(msg)
                .setPositiveButton(ok, (a, w) -> action.run()).setNegativeButton("Cancel", null).create();
        d.show();
        d.getWindow().setBackgroundDrawable(ui.shape(Ui.SURFACE, 20, Ui.STROKE, 1));
        d.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(danger ? Ui.BAD : Ui.ACCENT);
        d.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Ui.DIM);
    }

    // sleepsaver.conf is a tiny key=value file that sleepsaver.sh re-reads every few seconds.
    private String ssGet(String key, String def) {
        try {
            for (String l : Files.readAllLines(new File(Bridge.BASE, "sleepsaver.conf").toPath()))
                if (l.startsWith(key + "=")) def = l.substring(key.length() + 1).trim();
        } catch (IOException ignored) { }
        return def;
    }

    private void ssSet(String key, String val) {
        java.util.Map<String, String> m = new java.util.LinkedHashMap<>();
        for (String k : new String[]{"enabled", "delay", "bluetooth", "skip_charging", "doze"}) m.put(k, ssGet(k, k.equals("enabled") || k.equals("doze") ? "0" : k.equals("delay") ? "10" : "1"));
        m.put(key, val);
        StringBuilder sb = new StringBuilder();
        for (java.util.Map.Entry<String, String> e : m.entrySet()) sb.append(e.getKey()).append('=').append(e.getValue()).append('\n');
        try {
            Files.write(new File(Bridge.BASE, "sleepsaver.conf").toPath(), sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (IOException e) {
            toast("Could not save: " + e.getMessage());
        }
    }

    private void installScripts() {
        try {
            Bridge.BASE.mkdirs();
            for (String n : getAssets().list("")) {
                if (!n.endsWith(".sh")) continue;
                byte[] want;
                try (InputStream in = getAssets().open(n)) {
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    for (int r; (r = in.read(buf)) > 0; ) bo.write(buf, 0, r);
                    want = bo.toByteArray();
                }
                File f = new File(Bridge.BASE, n);
                if (f.exists() && Arrays.equals(Files.readAllBytes(f.toPath()), want)) continue;
                Files.write(f.toPath(), want);
            }
        } catch (IOException e) {
            toast("Script install failed: " + e.getMessage());
        }
    }

    private String label(String rel) { return Reminder.label(this, rel); }

    private Drawable appIcon(String rel) {
        if (!rel.startsWith("Android/") && !rel.startsWith("private/")) return null;
        try {
            return getPackageManager().getApplicationIcon(rel.substring(rel.lastIndexOf('/') + 1));
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    private static boolean safe(String rel) {
        return rel.matches("(Android/(data|obb)|private)/[A-Za-z0-9._]+") && !rel.contains("..");
    }

    private static long num(String s) {
        try { return Long.parseLong(s.trim()); } catch (NumberFormatException e) { return 0; }
    }

    private static String size(long kb) {
        return kb >= 1048576 ? String.format("%.1f GB", kb / 1048576.0) : String.format("%d MB", kb / 1024);
    }

    private static String mb(String v) {
        return v == null ? "?" : size(num(v) * 1024);
    }

    private void ui(Runnable r) { runOnUiThread(r); }

    private void toast(String s) { runOnUiThread(() -> Toast.makeText(this, s, Toast.LENGTH_SHORT).show()); }
}
