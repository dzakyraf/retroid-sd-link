package com.dzakyraf.retroid_sd_link;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.provider.Settings;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Nags the user after a reboot while they have links but have not yet tapped entrypoint.sh / boot.sh.
 * "Applied this boot" is link.sh's applied.boot marker (Settings boot_count) matching the current boot.
 */
public final class Reminder {
    private static final int NOTIFICATION_ID = 1, JOB_ID = 1;
    private static final String CHANNEL = "link_reminder";
    private static final ComponentName HANDHELD_SETTINGS =
            new ComponentName("com.rp.settings", "com.ro.settings.activity.MainSettingsActivity");

    /** rel paths from links.conf (readable by the app via all-files access). */
    static List<String> linkedRels() {
        List<String> rels = new ArrayList<>();
        try {
            for (String l : Files.readAllLines(new File(Bridge.BASE, "links.conf").toPath(), StandardCharsets.UTF_8)) {
                int bar = l.indexOf('|');
                if (bar > 0) rels.add(l.substring(0, bar));
            }
        } catch (Exception e) {
            // no links.conf yet
        }
        return rels;
    }

    static boolean appliedThisBoot(Context c) {
        try {
            String marker = new String(Files.readAllBytes(new File(Bridge.BASE, "applied.boot").toPath()), StandardCharsets.UTF_8).trim();
            return marker.equals(String.valueOf(Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, -1)));
        } catch (Exception e) {
            return false;
        }
    }

    /** Clears the notice when no longer needed; posts it only when {@code post} is true. */
    static void check(Context c, boolean post) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        List<String> rels = linkedRels();
        if (rels.isEmpty() || appliedThisBoot(c)) {
            nm.cancel(NOTIFICATION_ID);
            return;
        }
        if (post) nm.notify(NOTIFICATION_ID, build(c, nm, rels));
    }

    private static Notification build(Context c, NotificationManager nm, List<String> rels) {
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Link reminders", NotificationManager.IMPORTANCE_HIGH));
        StringBuilder names = new StringBuilder();
        for (int i = 0; i < rels.size() && i < 3; i++) {
            if (i > 0) names.append(", ");
            names.append(label(c, rels.get(i)));
        }
        if (rels.size() > 3) names.append(" +").append(rels.size() - 3);

        Intent app = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent openApp = PendingIntent.getActivity(c, 0, app, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Intent settings = new Intent().setComponent(HANDHELD_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        boolean haveSettings = c.getPackageManager().resolveActivity(settings, 0) != null;
        PendingIntent openSettings = PendingIntent.getActivity(c, 1, settings, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        String text = rels.size() + " linked " + (rels.size() == 1 ? "item is" : "items are") + " not mounted yet (" + names
                + "). Settings > Advanced > Run script as Root > entrypoint.sh, before you open your games.";
        Notification.Builder b = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_link)
                .setContentTitle("Run entrypoint.sh to mount your links")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setOnlyAlertOnce(true)
                .setContentIntent(haveSettings ? openSettings : openApp);
        b.addAction(new Notification.Action.Builder(null, "Open Retroid SD Link", openApp).build());
        return b.build();
    }

    static String label(Context c, String rel) {
        String last = rel.substring(rel.lastIndexOf('/') + 1);
        try {
            PackageManager pm = c.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(last, 0)).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return last;
        }
    }

    /** Re-checks every ~15 minutes (and across reboots) so the notice goes away once the script has run. */
    static void schedule(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js.getPendingJob(JOB_ID) != null) return;
        js.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(c, Job.class))
                .setPeriodic(15 * 60 * 1000L).setPersisted(true).build());
    }

    public static final class Boot extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent i) {
            if (!Intent.ACTION_BOOT_COMPLETED.equals(i.getAction())) return;
            schedule(c);
            check(c, true);
        }
    }

    public static final class Job extends JobService {
        @Override
        public boolean onStartJob(JobParameters p) {
            check(this, false);
            return false;
        }

        @Override
        public boolean onStopJob(JobParameters p) {
            return false;
        }
    }
}
