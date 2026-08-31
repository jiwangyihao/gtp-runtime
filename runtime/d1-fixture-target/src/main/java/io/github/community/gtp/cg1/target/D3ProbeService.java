package io.github.community.gtp.cg1.target;

import android.app.Service;
import android.content.ContentValues;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.database.Cursor;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Process;
import android.util.Log;
import com.android.vending.licensing.ILicenseV2ResultListener;
import com.android.vending.licensing.ILicensingService;
import java.util.Arrays;

/** D3 synthetic client for the same Provider and licensing capabilities used by the target. */
public final class D3ProbeService extends Service {
    private static final String TAG = "GtpD3Probe";
    private static final String LICENSING_ACTION =
            "com.android.vending.licensing.ILicensingService";

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            log("LICENSING_CONNECTED component=" + name + " uid=" + Process.myUid()
                    + " packages=" + Arrays.toString(getPackageManager().getPackagesForUid(Process.myUid())));
            try {
                Bundle extras = new Bundle();
                extras.putString("gtp_d3_probe", "unmodified-service-observation");
                ILicensingService.Stub.asInterface(binder).checkLicenseV2(
                        getPackageName(),
                        new ILicenseV2ResultListener.Stub() {
                            @Override public void verifyLicense(int responseCode, Bundle payload) {
                                log("LICENSING_CALLBACK responseCode=" + responseCode
                                        + " payloadKeys=" + (payload == null ? "null" : payload.keySet()));
                            }
                        },
                        extras);
                log("LICENSING_CALL_SENT package=" + getPackageName());
            } catch (Throwable error) {
                Log.e(TAG, "LICENSING_CALL_FAILED", error);
                log("LICENSING_CALL_FAILED type=" + error.getClass().getName()
                        + " message=" + error.getMessage());
            }
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            log("LICENSING_DISCONNECTED component=" + name);
        }

        @Override public void onBindingDied(ComponentName name) {
            log("LICENSING_BINDING_DIED component=" + name);
        }

        @Override public void onNullBinding(ComponentName name) {
            log("LICENSING_NULL_BINDING component=" + name);
        }
    };
    @Override public void onCreate() {
        super.onCreate();
        configureLicensing();
        probeProviders();
        Intent licensing = new Intent(LICENSING_ACTION).setPackage("com.android.vending");
        ResolveInfo resolvedInfo = getPackageManager().resolveService(
                licensing, PackageManagerCompat.MATCH_ALL);
        ComponentName resolved = resolvedInfo == null ? null : new ComponentName(
                resolvedInfo.serviceInfo.packageName, resolvedInfo.serviceInfo.name);
        boolean bound = bindService(licensing, connection, Context.BIND_AUTO_CREATE);
        log("LICENSING_BIND resolved=" + resolved + " bound=" + bound);
    }

    @Override public IBinder onBind(Intent intent) {
        return new android.os.Binder();
    }

    @Override public void onDestroy() {
        try {
            unbindService(connection);
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    private void configureLicensing() {
        Uri uri = Uri.parse("content://com.google.android.gms.microg.settings/vending");
        ContentValues values = new ContentValues();
        values.put("vending_licensing", true);
        int updated = getContentResolver().update(uri, values, null, null);
        try (Cursor cursor = getContentResolver().query(
                uri, new String[]{"vending_licensing"}, null, null, null)) {
            String value = cursor != null && cursor.moveToFirst()
                    ? Integer.toString(cursor.getInt(0)) : "unavailable";
            log("VENDING_SETTING updated=" + updated + " licensing=" + value);
        }
    }

    private void probeProviders() {
        try (Cursor cursor = getContentResolver().query(
                Uri.parse("content://com.google.android.gsf.gservices/main"),
                new String[]{"name", "value"},
                null,
                new String[]{"android_id"},
                null)) {
            log("GSERVICES_QUERY cursor=" + (cursor != null)
                    + " count=" + (cursor == null ? -1 : cursor.getCount()));
        } catch (Throwable error) {
            Log.e(TAG, "GSERVICES_QUERY_FAILED", error);
            log("GSERVICES_QUERY_FAILED type=" + error.getClass().getName()
                    + " message=" + error.getMessage());
        }

        try (Cursor cursor = getContentResolver().query(
                Uri.parse("content://com.google.android.gms.microg.settings/check-in"),
                new String[]{"androidId"},
                null,
                null,
                null)) {
            String value = cursor != null && cursor.moveToFirst()
                    ? Long.toUnsignedString(cursor.getLong(0)) : "unavailable";
            log("CHECKIN_QUERY cursor=" + (cursor != null)
                    + " count=" + (cursor == null ? -1 : cursor.getCount())
                    + " androidId=" + value);
        } catch (Throwable error) {
            Log.e(TAG, "CHECKIN_QUERY_FAILED", error);
            log("CHECKIN_QUERY_FAILED type=" + error.getClass().getName()
                    + " message=" + error.getMessage());
        }
    }

    private void log(String message) {
        Log.i(TAG, message);
    }

    private static final class PackageManagerCompat {
        static final int MATCH_ALL = 0x00020000;
    }
}
