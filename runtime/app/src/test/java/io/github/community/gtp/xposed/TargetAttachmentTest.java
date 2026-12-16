package io.github.community.gtp.xposed;

import android.app.Activity;
import android.app.Application;
import android.app.Service;
import android.content.ContextWrapper;
import android.content.Intent;
import android.os.IBinder;
import de.robv.android.xposed.XC_MethodHook.MethodHookParam;
import io.github.community.gtp.host.ContainerProcesses;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import static org.junit.Assert.*;

public class TargetAttachmentTest {
  private final AtomicReference<Application> started = new AtomicReference<>();

  private Application attach(Object receiver, String pkg, boolean threw) {
    MethodHookParam p = new MethodHookParam();
    p.thisObject = receiver;
    p.args = new Object[]{new ContextWrapper(null) {
      @Override public String getPackageName() { return pkg; }
    }};
    if (threw) p.setThrowable(new IllegalStateException("attach failed"));
    return GtpXposedEntry.claimApplication(p, "sample.game", started);
  }

  @Test public void onlySuccessfulTargetApplicationCanClaimTheOnceFlag() {
    assertNull(attach(new Activity(), "sample.game", false));
    assertNull(attach(new Service() {
      @Override public IBinder onBind(Intent intent) { return null; }
    }, "sample.game", false));
    Application app = new Application();
    assertNull(attach(app, "other.game", false));
    assertNull(attach(app, "sample.game", true));
    assertNull(started.get());
    assertSame(app, attach(app, "sample.game", false));
    assertNull(attach(new Application(), "sample.game", false));
    assertSame(app, started.get());
  }

  @Test public void onlyVirtualComponentsNeedEarlyContainerLifecycle() {
    for (String proc : new String[]{"demo.host:black", "demo.host:p0", "demo.host:p49"}) {
      assertTrue(proc, ContainerProcesses.needsEarlyAttach("demo.host", proc, ":black", 50));
    }
    for (String proc : new String[]{"demo.host", "demo.host:worker", "demo.host:p50", "demo.host:p", "demo.host:p00", "demo.host:p-2", "other:p0"}) {
      assertFalse(proc, ContainerProcesses.needsEarlyAttach("demo.host", proc, ":black", 50));
    }
  }
}
