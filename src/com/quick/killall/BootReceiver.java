package com.quick.killall;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        final PendingResult pr = goAsync();
        new Thread(() -> {
            for (int i = 0; i < 36; i++) {
                if (AdbClient.startShizuku(context)) {
                    Log.i("BootReceiver", "shizuku started after boot");
                    SelfUpdate.check(context);
                    pr.finish();
                    return;
                }
                try { Thread.sleep(5000); } catch (InterruptedException ignored) {}
            }
            Log.w("BootReceiver", "shizuku start failed");
            pr.finish();
        }).start();
    }
}
