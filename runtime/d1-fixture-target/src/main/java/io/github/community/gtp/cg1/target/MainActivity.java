package io.github.community.gtp.cg1.target;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;
import android.security.NetworkSecurityPolicy;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.InstallSourceInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Process;
import android.util.Log;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class MainActivity extends Activity {
    public static final String TAG = "Cg1Target";
    private WebView webView;

    public static String hookTarget() {
        return "ORIGINAL";
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        verifyHostBoundaries();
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
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.addView(view);
        webView = new WebView(this);
        if (webView.getSettings().getBlockNetworkLoads()) {
            throw new AssertionError("WebView incorrectly disabled networking for INTERNET permission");
        }
        webView.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView page, String url) {
                if (!"GTP_WEBVIEW_READY".equals(page.getTitle())) {
                    throw new AssertionError("WebView renderer did not parse the fixture document");
                }
                Log.i(TAG, "WEBVIEW_RENDERED title=" + page.getTitle());
            }
        });
        layout.addView(webView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(layout);
        webView.loadDataWithBaseURL("https://fixture.gtp.invalid/",
                "<!doctype html><html><head><meta charset='utf-8'><title>GTP_WEBVIEW_READY</title></head>"
                        + "<body><h1>WebView 原生渲染回归</h1><p>真实 renderer 已解析本地页面。</p></body></html>",
                "text/html", "UTF-8", null);
        bindService(new Intent(this, ProbeService.class), new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder service) {
                Log.i(TAG, "SERVICE_CONNECTED component=" + name);
            }
            @Override public void onServiceDisconnected(ComponentName name) {
                Log.i(TAG, "SERVICE_DISCONNECTED component=" + name);
            }
        }, Context.BIND_AUTO_CREATE);
    }

    @Override protected void onDestroy() {
        if (webView != null) webView.destroy();
        super.onDestroy();
    }

    private void verifyHostBoundaries() {
        PackageManager pm = getPackageManager();
        if (pm.isInstantApp() || pm.isInstantApp("android")) {
            throw new AssertionError("Full APK or system package reported as instant app");
        }
        int internet = checkSelfPermission(android.Manifest.permission.INTERNET);
        int privileged = checkSelfPermission(android.Manifest.permission.MODIFY_PHONE_STATE);
        if (internet != PackageManager.PERMISSION_GRANTED || privileged != PackageManager.PERMISSION_DENIED) {
            throw new AssertionError("Permission view differs from host grants: internet="
                    + internet + " privileged=" + privileged);
        }
        Log.i(TAG, "HOST_PERMISSION_OK internet=granted privileged=denied");
        try {
            PackageInfo systemPackage = pm.getPackageInfo("android", 0);
            ApplicationInfo systemApp = pm.getApplicationInfo("android", 0);
            if (!"android".equals(systemPackage.packageName)
                    || !"android".equals(systemApp.packageName)
                    || systemPackage.applicationInfo.uid != systemApp.uid
                    || (systemApp.flags & ApplicationInfo.FLAG_SYSTEM) == 0
                    || systemApp.uid == getApplicationInfo().uid) {
                throw new AssertionError("Host system package lost its identity in the guest view");
            }
            if (pm.hasSystemFeature(PackageManager.FEATURE_WEBVIEW)) {
                PackageInfo provider = WebView.getCurrentWebViewPackage();
                if (provider == null) throw new AssertionError("System WebView is hidden from guest");
                PackageInfo hostProvider = pm.getPackageInfo(provider.packageName, PackageManager.GET_SERVICES);
                ApplicationInfo hostApp = pm.getApplicationInfo(provider.packageName, 0);
                if (hostProvider.getLongVersionCode() != provider.getLongVersionCode()
                        || hostApp.uid != provider.applicationInfo.uid
                        || !hostApp.sourceDir.equals(provider.applicationInfo.sourceDir)) {
                    throw new AssertionError("WebView provider identity differs across host queries");
                }
                ServiceInfo renderer = null;
                if (hostProvider.services != null) for (ServiceInfo service : hostProvider.services) {
                    if ((service.flags & ServiceInfo.FLAG_ISOLATED_PROCESS) != 0) {
                        renderer = service;
                        break;
                    }
                }
                if (renderer == null) throw new AssertionError("WebView has no isolated renderer service");
                ServiceInfo resolved = pm.getServiceInfo(new ComponentName(renderer.packageName, renderer.name), 0);
                if (resolved.applicationInfo.uid != hostApp.uid
                        || (resolved.flags & ServiceInfo.FLAG_ISOLATED_PROCESS) == 0) {
                    throw new AssertionError("WebView renderer lost host identity or isolation");
                }
                Log.i(TAG, "HOST_WEBVIEW_OK provider=" + provider.packageName + " renderer=" + renderer.name);
            }
        } catch (PackageManager.NameNotFoundException error) {
            throw new AssertionError("Host package lookup used the virtual Android user", error);
        }
        Intent intent = new Intent("io.github.community.gtp.cg1.target.PENDING_PROBE")
                .setPackage(getPackageName());
        PendingIntent pending = PendingIntent.getBroadcast(this, 61721, intent,
                PendingIntent.FLAG_CANCEL_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        try {
            PendingIntent existing = PendingIntent.getBroadcast(this, 61721, intent,
                    PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
            if (pending == null || !pending.equals(existing)) {
                throw new AssertionError("PendingIntent lookup lost sender identity");
            }
        } finally {
            if (pending != null) pending.cancel();
        }
        if (PendingIntent.getBroadcast(this, 61721, intent,
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE) != null) {
            throw new AssertionError("Cancelled PendingIntent remains registered");
        }
        IntentFilter batteryFilter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
        Intent sticky = registerReceiver(null, batteryFilter);
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent received) {}
        };
        registerReceiver(receiver, batteryFilter, Context.RECEIVER_NOT_EXPORTED);
        unregisterReceiver(receiver);
        if (sticky == null || sticky.getIntExtra("scale", 0) <= 0) {
            throw new AssertionError("System sticky broadcast was not delivered");
        }
        NetworkSecurityPolicy policy = NetworkSecurityPolicy.getInstance();
        if (policy.isCleartextTrafficPermitted("example.com")
                || !policy.isCleartextTrafficPermitted("fixture.gtp.invalid")) {
            throw new AssertionError("Guest network policy differs from its manifest");
        }
        Log.i(TAG, "HOST_BOUNDARIES_OK instant=false pendingLookup=true pendingCancelled=true"
                + " stickyBattery=true dynamicReceiver=true guestNetworkPolicy=true hostSystemPackage=true");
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
