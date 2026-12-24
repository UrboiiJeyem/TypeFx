package com.jeyemz.typefx;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

/** Asks GitHub for the latest TypeFx release. Only runs when the settings app is open. */
final class Updater {
    static final String API = "https://api.github.com/repos/UrboiiJeyem/TypeFx/releases/latest";
    static final String RELEASES = "https://github.com/UrboiiJeyem/TypeFx/releases";
    static final String ISSUES = "https://github.com/UrboiiJeyem/TypeFx/issues/new";

    static final class Result {
        boolean ok;
        boolean newer;
        String version = "";
        String url = RELEASES;
        String notes = "";
    }

    interface Callback {
        void done(Result r);
    }

    static void check(final String current, final Callback cb) {
        new Thread(() -> {
            Result r = new Result();
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(API).openConnection();
                c.setConnectTimeout(7000);
                c.setReadTimeout(7000);
                c.setRequestProperty("Accept", "application/vnd.github+json");
                c.setRequestProperty("User-Agent", "TypeFx-update-check");
                if (c.getResponseCode() == 200) {
                    StringBuilder sb = new StringBuilder();
                    try (BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"))) {
                        String line;
                        while ((line = br.readLine()) != null) sb.append(line).append('\n');
                    }
                    JSONObject j = new JSONObject(sb.toString());
                    String tag = j.optString("tag_name", "");
                    r.version = tag.replaceFirst("^[vV]", "");
                    String u = j.optString("html_url", "");
                    if (u.startsWith("https://github.com/")) r.url = u;
                    String body = j.optString("body", "").trim();
                    r.notes = body.length() > 700 ? body.substring(0, 700) + "…" : body;
                    r.ok = !r.version.isEmpty();
                    r.newer = r.ok && isNewer(r.version, current);
                }
            } catch (Throwable ignored) {
            } finally {
                if (c != null) c.disconnect();
            }
            final Result out = r;
            new Handler(Looper.getMainLooper()).post(() -> cb.done(out));
        }).start();
    }

    /** True when version a is higher than b, comparing the numbers part by part (4.10 > 4.9). */
    static boolean isNewer(String a, String b) {
        String[] x = a.split("[^0-9]+");
        String[] y = b.split("[^0-9]+");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length && !x[i].isEmpty() ? Integer.parseInt(x[i]) : 0;
            int q = i < y.length && !y[i].isEmpty() ? Integer.parseInt(y[i]) : 0;
            if (p != q) return p > q;
        }
        return false;
    }
}
