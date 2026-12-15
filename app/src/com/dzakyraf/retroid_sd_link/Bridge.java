package com.dzakyraf.retroid_sd_link;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Talks to the root runner through its cmd / output.log files (same protocol as retroidRootRunner.sh). */
final class Bridge {
    static final File BASE = new File("/sdcard/retroid-sd-link");
    static final File LOG = new File(BASE, "output.log");
    private static final Pattern EXIT = Pattern.compile("=== exit (\\d+) ===");

    static final class Result {
        final int code;
        final String out;
        final boolean timedOut;

        Result(int code, String out, boolean timedOut) {
            this.code = code;
            this.out = out;
            this.timedOut = timedOut;
        }
    }

    private static String readFrom(long off) {
        try (RandomAccessFile f = new RandomAccessFile(LOG, "r")) {
            long len = f.length();
            if (len <= off) return "";
            byte[] b = new byte[(int) (len - off)];
            f.seek(off);
            f.readFully(b);
            return new String(b, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    /** Blocks until the runner reports the command's exit, or the timeout passes. */
    static synchronized Result run(String cmd, int timeoutSec, Consumer<String> live) {
        String id = "rl" + System.nanoTime();
        long off = LOG.length();
        try {
            File tmp = new File(BASE, "cmd.tmp");
            Files.write(tmp.toPath(), ("# id:" + id + "\n" + cmd + "\n").getBytes(StandardCharsets.UTF_8));
            Files.move(tmp.toPath(), new File(BASE, "cmd").toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            return new Result(-2, "cannot write command: " + e.getMessage(), false);
        }
        long end = System.currentTimeMillis() + timeoutSec * 1000L;
        String body = "";
        while (System.currentTimeMillis() < end) {
            try {
                Thread.sleep(400);
            } catch (InterruptedException e) {
                break;
            }
            String s = readFrom(off);
            int h = s.indexOf("# id:" + id);
            if (h < 0) continue;
            int o = s.indexOf("--- output ---\n", h);
            if (o < 0) continue;
            String rest = s.substring(o + 15);
            Matcher m = EXIT.matcher(rest);
            if (m.find()) return new Result(Integer.parseInt(m.group(1)), rest.substring(0, m.start()), false);
            body = rest;
            if (live != null) live.accept(body);
        }
        new File(BASE, "cmd").delete();
        return new Result(-1, body, true);
    }
}
