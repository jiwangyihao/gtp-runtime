package io.github.community.gtp.cg1.target;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ApplicationInfo;
import android.content.pm.InstallSourceInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Process;
import android.util.Log;
import android.widget.TextView;

public final class MainActivity extends Activity {
    public static final String TAG = "Cg1Target";

    public static String hookTarget() {
        return "ORIGINAL";
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        int count = getSharedPreferences("cg1", MODE_PRIVATE).getInt("launchCount", 0) + 1;
        getSharedPreferences("cg1", MODE_PRIVATE).edit().putInt("launchCount", count).apply();
        String provider = queryProvider("io.github.community.gtp.cg1.target.provider");
        String peerProvider = queryProvider("io.github.community.gtp.d1.peer.provider");
        ApplicationInfo appInfo = getApplicationInfo();
        String installer;
        try {
            InstallSourceInfo source = getPackageManager().getInstallSourceInfo(getPackageName());
            installer = source.getInitiatingPackageName() + "/"
                    + source.getOriginatingPackageName() + "/"
                    + source.getInstallingPackageName();
        } catch (PackageManager.NameNotFoundException error) {
            installer = "error:" + error.getMessage();
        }
        String message = "TARGET_READY hook=" + hookTarget() + " count=" + count
                + " provider=" + provider + " peer=" + peerProvider
                + " uid=" + Process.myUid() + " appUid=" + appInfo.uid
                + " installer=" + installer;
        Log.i(TAG, message);
        TextView view = new TextView(this);
        view.setText(message);
        view.setTextSize(24);
        setContentView(view);
        bindService(new Intent(this, ProbeService.class), new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder service) {
                Log.i(TAG, "SERVICE_CONNECTED component=" + name);
            }
            @Override public void onServiceDisconnected(ComponentName name) {
                Log.i(TAG, "SERVICE_DISCONNECTED component=" + name);
            }
        }, Context.BIND_AUTO_CREATE);
    }

    private String queryProvider(String authority) {
        try (Cursor cursor = getContentResolver().query(
                android.net.Uri.parse("content://" + authority + "/state"),
                null, null, null, null)) {
            return cursor != null && cursor.moveToFirst() ? cursor.getString(0) : "none";
        } catch (Throwable error) {
            return "error:" + error.getClass().getSimpleName();
        }
    }
}
