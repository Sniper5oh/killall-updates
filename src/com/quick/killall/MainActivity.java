package com.quick.killall;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Parcel;
import android.util.Log;
import android.widget.Toast;
import java.lang.reflect.Method;
import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {

    private static final String TAG = "KillAll";
    private final Handler handler = new Handler();
    private boolean handled = false;
    private boolean updateDone = false;
    private boolean killDone = false;

    private final Binder replyBinder = new Binder() {
        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (code == 1) {
                try {
                    IBinder service = data.readStrongBinder();
                    data.readString();
                    Shizuku.onBinderReceived(service, getPackageName());
                    Log.i(TAG, "shizuku binder received");
                    handler.post(MainActivity.this::onBinderReady);
                    return true;
                } catch (Throwable t) {
                    Log.e(TAG, "binder transact failed", t);
                }
            }
            return false;
        }
    };

    private final Shizuku.OnRequestPermissionResultListener permListener =
            (requestCode, grantResult) -> {
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    killViaShizuku();
                } else {
                    toast("Shizuku permission denied");
                }
                killDone = true;
                maybeFinish();
            };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SelfUpdate.check(this, () -> {
            updateDone = true;
            handler.post(this::maybeFinish);
        });
        handler.postDelayed(() -> {
            updateDone = true;
            maybeFinish();
        }, 30000);
        Shizuku.addRequestPermissionResultListener(permListener);
        Shizuku.addBinderReceivedListenerSticky(this::onBinderReady);
        if (Shizuku.pingBinder()) {
            onBinderReady();
            return;
        }
        requestBinder();
        handler.postDelayed(this::requestBinder, 1500);
        handler.postDelayed(this::fallbackKill, 4000);
    }

    private void requestBinder() {
        if (Shizuku.pingBinder()) { onBinderReady(); return; }
        Bundle extra = new Bundle();
        extra.putBinder("binder", replyBinder);
        sendBroadcast(new Intent("rikka.shizuku.intent.action.REQUEST_BINDER")
                .setPackage("moe.shizuku.privileged.api")
                .putExtra("data", extra));
        Log.i(TAG, "requested binder");
    }

    private void onBinderReady() {
        if (handled || !Shizuku.pingBinder()) return;
        handled = true;
        handler.removeCallbacksAndMessages(null);
        int perm = Shizuku.checkSelfPermission();
        Log.i(TAG, "binder ready perm=" + perm);
        if (perm == PackageManager.PERMISSION_GRANTED) {
            killViaShizuku();
            killDone = true;
            maybeFinish();
        } else {
            Shizuku.requestPermission(0);
        }
    }

    private void killViaShizuku() {
        String cmd = "pm list packages -3 | cut -d: -f2"
                + " | grep -vE '^(com\\\\.quick\\\\.killall|moe\\\\.shizuku\\\\.privileged\\\\.api)$'"
                + " | while read p; do am force-stop $p; echo $p; done";
        try {
            Method m = Shizuku.class.getDeclaredMethod("newProcess",
                    String[].class, String[].class, String.class);
            m.setAccessible(true);
            Process proc = (Process) m.invoke(null,
                    new String[]{"sh", "-c", cmd}, null, null);
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(proc.getInputStream()));
            int n = 0;
            for (String line = r.readLine(); line != null; line = r.readLine()) n++;
            int rc = proc.waitFor();
            Log.i(TAG, "force-stop rc=" + rc + " pkgs=" + n);
            toast("Force-stopped " + n + " apps");
        } catch (Throwable t) {
            Log.e(TAG, "shizuku kill failed", t);
            toast("Shizuku kill failed: " + t.getMessage());
        }
    }

    private void fallbackKill() {
        if (handled) return;
        handled = true;
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        int n = 0;
        for (PackageInfo p : getPackageManager().getInstalledPackages(0)) {
            String name = p.packageName;
            if (name.equals(getPackageName())) continue;
            if ((p.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0) continue;
            try { am.killBackgroundProcesses(name); n++; } catch (Exception ignored) {}
        }
        toast(n + " background apps stopped");
        killDone = true;
        maybeFinish();
    }

    private void maybeFinish() {
        if (updateDone && killDone) handler.postDelayed(this::finish, 1200);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
