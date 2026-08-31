package io.github.community.gtp.d1.peer;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.util.Log;

public final class ProbeService extends Service {
    private final Binder binder = new Binder();
    @Override public IBinder onBind(Intent intent) {
        Log.i(MainActivity.TAG, "PEER_SERVICE_BOUND");
        return binder;
    }
}
