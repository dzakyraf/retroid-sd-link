package dev.retroidlink;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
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
    private static final String LINK = "sh /sdcard/retroidRootRunner/link.sh ";
    private static final Pattern LIST_LINE = Pattern.compile("^(.+?)  \\[(ext4-image|plain)\\]  \\[(MOUNTED|not mounted)\\]$");
    private static final int LINKS = 0, OFFLOAD = 1, GUIDE = 2;

    private final ExecutorService ex = Executors.newSingleThreadExecutor();
    private final Map<String, String> env = new HashMap<>();
    private final List<String[]> links = new ArrayList<>();   // rel, mode, state
    private List<String[]> offloadRows;                        // null = not scanned yet
    private final Set<String> existing = new HashSet<>();      // every Android/{data,obb}/<pkg> dir that exists
    private String browse;                                     // folder picker: null = closed, "" = /sdcard
    private volatile boolean busy;
    private boolean runnerOn;
    private int tab = LINKS;

    private Ui ui;
    private LinearLayout content, consoleCard;
    private TextView consoleTitle, console;
    private ProgressBar progress;
    private final View[] navs = new View[3];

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
        progress.setVisibility(View.INVISIBLE);
        main.addView(progress, Ui.lp(-1, ui.dp(3)));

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
        if (tab == OFFLOAD && browse != null) {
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

        int[] icons = {R.drawable.ic_link, R.drawable.ic_sd, R.drawable.ic_guide};
        String[] names = {"Links", "Offload", "Guide"};
        for (int i = 0; i < 3; i++) {
            final int t = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setClickable(true);
            item.setFocusable(true);
            item.setTag(new Object[]{ui.icon(icons[i], Ui.DIM, 22), ui.text(names[i], 11, Ui.DIM, true)});
            item.addView((View) ((Object[]) item.getTag())[0]);
            item.addView(Ui.margin((View) ((Object[]) item.getTag())[1], 0, ui.dp(3), 0, 0));
            item.setOnClickListener(v -> { tab = t; if (t != OFFLOAD) browse = null; if (!busy) consoleCard.setVisibility(View.GONE); render(); });
            navs[i] = item;
            rail.addView(Ui.margin(item, 0, 0, 0, ui.dp(8)), Ui.lp(ui.dp(68), ui.dp(60)));
        }
        return rail;
    }

    private void styleNav() {
        for (int i = 0; i < 3; i++) {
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
        if (rescan) offloadRows = null;
        if (!Environment.isExternalStorageManager()) {
            runnerOn = false;
            tab = GUIDE;
            render();
            return;
        }
        installScripts();
        ex.execute(() -> {
            Bridge.Result ping = Bridge.run("echo pong", 4, null);
            runnerOn = ping.code == 0 && ping.out.contains("pong");
            env.clear();
            links.clear();
            if (runnerOn) {
                for (String l : Bridge.run(LINK + "info", 20, null).out.split("\n")) {
                    String[] p = l.trim().split("\\|", 3);
                    if (p.length == 3 && p[0].equals("ENV")) env.put(p[1], p[2]);
                }
                for (String l : Bridge.run(LINK + "list", 20, null).out.split("\n")) {
                    Matcher m = LIST_LINE.matcher(l.trim());
                    if (m.matches()) links.add(new String[]{m.group(1), m.group(2), m.group(3)});
                }
            }
            ui(this::render);
        });
    }

    private void render() {
        styleNav();
        content.removeAllViews();
        if (tab == LINKS) renderLinks();
        else if (tab == OFFLOAD) renderOffload();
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
        chips.addView(ui.chip(runnerOn ? "Runner on" : "Runner off", runnerOn ? Ui.OK : Ui.BAD));
        if (runnerOn) {
            chips.addView(Ui.margin(ui.chip("SD " + mb(env.get("sd_free_mb")) + " free", Ui.ACCENT), ui.dp(8), 0, 0, 0));
            chips.addView(Ui.margin(ui.chip("Internal " + mb(env.get("int_free_mb")) + " free", Ui.ACCENT), ui.dp(8), 0, 0, 0));
            boolean perm = "Permissive".equals(env.get("selinux"));
            chips.addView(Ui.margin(ui.chip("SELinux " + env.get("selinux"), perm ? Ui.OK : Ui.WARN), ui.dp(8), 0, 0, 0));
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
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    private View gap() { return Ui.margin(new View(this), 0, 0, 0, ui.dp(12)); }

    // ---------- Links ----------

    private void renderLinks() {
        header("Links", runnerOn ? mountedCount() + " of " + links.size() + " links mounted" : "Runner is not reachable");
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
            empty.addView(ui.button("Offload a game", Ui.PRIMARY, v -> { tab = OFFLOAD; render(); }));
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
        tags.addView(ui.tag(l[1].equals("ext4-image") ? "EXT4" : "PLAIN", Ui.ACCENT));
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
        header("Offload a game", browse == null ? "Tap a folder to move it to the SD card" : "Choose a folder to link to the SD card");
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
            List<String[]> rows = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (String l : r.out.split("\n")) {
                String[] p = l.trim().split("\\|");
                if (p.length != 4 || !p[0].equals("SIZE") || !safe(p[1])) continue;
                seen.add(p[1]);
                if (p[3].equals("0") && num(p[2]) > 20 * 1024) rows.add(p);
            }
            Collections.sort(rows, (a, c) -> Long.compare(num(c[2]), num(a[2])));
            ui(() -> {
                busy = false;
                setBusy(false);
                existing.clear();
                existing.addAll(seen);
                offloadRows = rows;
                if (tab == OFFLOAD) render();
            });
        });
    }

    private View section(String title) {
        return Ui.margin(ui.text(title, 15, Ui.TEXT, true), 0, ui.dp(4), 0, ui.dp(10));
    }

    /** A tappable row: app icon or letter tile, name, path, a right-hand widget and an optional line below. */
    private View entryCard(String rel, String name, View right, View below, View.OnClickListener l) {
        LinearLayout card = ui.tappableCard(l);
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
        header("Setup guide", "Checklist and boot steps");

        LinearLayout status = ui.card();
        status.addView(ui.text("Status", 15, Ui.TEXT, true));
        status.addView(statusRow(granted, "All-files access", granted ? null : "Grant",
                v -> startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName())))));
        status.addView(statusRow(scripts, "Scripts installed on the device", scripts ? null : "Install", v -> { installScripts(); render(); }));
        status.addView(statusRow(runnerOn, "Root runner is running", runnerOn ? null : "Recheck", v -> refresh()));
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
        boot.addView(step(3, "Pick /sdcard/retroidRootRunner/entrypoint.sh\nThis re-links everything and starts the runner this app needs.", null));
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

    // ---------- helpers ----------

    private boolean runnerNeeded() {
        if (runnerOn) return true;
        LinearLayout card = ui.card();
        card.addView(ui.text("The root runner is not running", 16, Ui.TEXT, true));
        card.addView(Ui.margin(ui.text("This app drives the root runner (or it lacks file access). Follow the Guide to start it.", 13, Ui.DIM, false), 0, ui.dp(4), 0, ui.dp(14)));
        card.addView(ui.button("Open guide", Ui.PRIMARY, v -> { tab = GUIDE; render(); }));
        content.addView(card);
        return false;
    }

    private void setBusy(boolean on) { progress.setVisibility(on ? View.VISIBLE : View.INVISIBLE); }

    /** Runs a root command, streaming its output into the console card. */
    private void exec(String title, String cmd, int timeoutSec, Runnable after) {
        if (busy) { toast("Another operation is running"); return; }
        busy = true;
        setBusy(true);
        consoleCard.setVisibility(View.VISIBLE);
        console.setVisibility(View.VISIBLE);
        consoleTitle.setText("Output - " + title + " (running)");
        console.setText("");
        ex.execute(() -> {
            Bridge.Result r = Bridge.run(cmd, timeoutSec, s -> ui(() -> showOutput(s)));
            ui(() -> {
                busy = false;
                setBusy(false);
                consoleTitle.setText("Output - " + title + (r.timedOut ? " (timed out)" : r.code == 0 ? " (done)" : " (failed, exit " + r.code + ")"));
                showOutput(r.out + (r.timedOut ? "\nTimed out waiting for the runner - is it running?" : ""));
                if (after != null) after.run();
            });
        });
    }

    private void showOutput(String s) {
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder();
        for (String line : s.split("\n", -1)) {
            int start = sb.length();
            sb.append(line).append('\n');
            int c = line.startsWith("OK") ? Ui.OK : line.startsWith("FAIL") || line.contains("ERROR") ? Ui.BAD : 0;
            if (c != 0) sb.setSpan(new android.text.style.ForegroundColorSpan(c), start, sb.length(), 0);
        }
        console.setText(sb);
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
        if (!rel.startsWith("Android/")) return null;
        try {
            return getPackageManager().getApplicationIcon(rel.substring(rel.lastIndexOf('/') + 1));
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    private static boolean safe(String rel) {
        return rel.matches("Android/(data|obb)/[A-Za-z0-9._]+") && !rel.contains("..");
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
