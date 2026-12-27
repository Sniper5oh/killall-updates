package com.quick.killall;

import android.content.Context;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import rikka.shizuku.Shizuku;

public class SelfUpdate {
    private static final String TAG = "SelfUpdate";
    private static final String BASE =
            "https://github.com/Sniper5oh/killall-updates/releases/latest/download";
    private static final String VERSION_URL = BASE + "/version.json";
    private static final String APK_URL = BASE + "/killall.apk";

    public static void check(Context ctx, Runnable onDone) {
        final Context app = ctx.getApplicationContext();
        new Thread(() -> {
            try {
                String json = fetch(VERSION_URL + "?t=" + System.currentTimeMillis());
                int remote = Integer.parseInt(
                        json.replaceAll(".*\"versionCode\"\\s*:\\s*", "").replaceAll("[^0-9].*", ""));
                int local = app.getPackageManager()
                        .getPackageInfo(app.getPackageName(), 0).versionCode;
                Log.i(TAG, "local=" + local + " remote=" + remote);
                if (remote <= local) return;
                File apk = new File(app.getCacheDir(), "update.apk");
                download(APK_URL, apk);
                install(app, apk);
            } catch (Throwable t) {
                Log.e(TAG, "update check failed", t);
            }
            if (onDone != null) onDone.run();
        }, "selfupdate").start();
    }

    private static String fetch(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(15000);
        c.setInstanceFollowRedirects(true);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (InputStream is = c.getInputStream()) {
            byte[] buf = new byte[8192];
            for (int r = is.read(buf); r > 0; r = is.read(buf)) bos.write(buf, 0, r);
        }
        return bos.toString("UTF-8");
    }

    private static void download(String url, File out) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setInstanceFollowRedirects(true);
        try (InputStream is = c.getInputStream(); OutputStream os = new FileOutputStream(out)) {
            byte[] buf = new byte[16384];
            for (int r = is.read(buf); r > 0; r = is.read(buf)) os.write(buf, 0, r);
        }
    }

    private static void install(Context ctx, File apk) throws Exception {
        Method m = Shizuku.class.getDeclaredMethod("newProcess",
                String[].class, String[].class, String.class);
        m.setAccessible(true);
        Process p = (Process) m.invoke(null, new String[]{"sh", "-c",
                "cat > /data/local/tmp/killall_u.apk"
                + " && pm install -r /data/local/tmp/killall_u.apk"
                + " ; rm -f /data/local/tmp/killall_u.apk"}, null, null);
        OutputStream os = p.getOutputStream();
        InputStream fis = new java.io.FileInputStream(apk);
        byte[] buf = new byte[16384];
        for (int r = fis.read(buf); r > 0; r = fis.read(buf)) os.write(buf, 0, r);
        fis.close();
        os.close();
        int rc = p.waitFor();
        Log.i(TAG, "pm install rc=" + rc);
    }
}
