// SPDX-License-Identifier: GPL-3.0-only
package io.github.community.gtp.host;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import com.rosan.installer.App;
import com.rosan.installer.ui.gtp.GtpHostViewModel;
import io.github.community.gtp.runtime.InstallationQueryStore;
import java.io.File;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowApplication;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE, application = Application.class)
public class GtpInstallationQueryProcessTest {
  private String previousProcess;
  private Context base;
  private boolean requestedResources;

  @Before public void setUp() {
    previousProcess = Application.getProcessName();
    base = new ContextWrapper(RuntimeEnvironment.getApplication().getBaseContext()) {
      @Override public Resources getResources() {
        requestedResources = true;
        return Resources.getSystem();
      }
    };
  }

  @After public void restoreProcess() {
    ShadowApplication.setProcessName(previousProcess);
  }

  private App attach(String process) {
    ShadowApplication.setProcessName(process);
    App app = new App();
    shadowOf(app).callAttach(base);
    return app;
  }

  @Test public void coldQueryWorksWithoutContainerResources() throws Exception {
    App app = attach(base.getPackageName() + ":installation_query");
    assertFalse(requestedResources);
    app.onCreate();

    JSONObject result = new JSONObject(GtpHostViewModel.forInstallationQuery(app)
        .queryInstallation("1", "sample.cold.query"));
    assertEquals("unknown", result.getString("status"));
    assertEquals("isolated_record_missing", result.getString("reason"));
    assertFalse(InstallationQueryStore.root(new File(base.getApplicationInfo().dataDir)).toFile().exists());
    assertNull(shadowOf(app).peekNextStartedService());
    assertTrue(shadowOf(app).getBoundServiceConnections().isEmpty());
  }

  @Test public void otherProcessesStillRequireTheContainerServiceName() {
    String host = base.getPackageName();
    for (String process : new String[]{host, host + ":worker", host + ":black", host + ":p0",
        host + ":installation_query_extra", host + ".other:installation_query"}) {
      assertThrows(process, Resources.NotFoundException.class, () -> attach(process));
    }
  }
}
