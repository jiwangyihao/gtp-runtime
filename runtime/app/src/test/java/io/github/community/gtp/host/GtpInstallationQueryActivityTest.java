// SPDX-License-Identifier: GPL-3.0-only
package io.github.community.gtp.host;

import static org.junit.Assert.*;
import android.app.Application;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import io.github.community.gtp.runtime.InstallationQueryStore;
import java.io.File;
import java.util.Collections;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.android.controller.ActivityController;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, manifest = Config.NONE, application = Application.class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.LEGACY)
public class GtpInstallationQueryActivityTest {
  private <T extends View> T find(View root, String description, Class<T> type) {
    if (type.isInstance(root) && description.contentEquals(root.getContentDescription() == null ? "" : root.getContentDescription())) return type.cast(root);
    if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
      T child = find(((ViewGroup) root).getChildAt(i), description, type);
      if (child != null) return child;
    }
    return null;
  }
  private Button button(View root) {
    if (root instanceof Button) return (Button) root;
    if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
      Button child = button(((ViewGroup) root).getChildAt(i)); if (child != null) return child;
    }
    return null;
  }

  @Test public void coldSurfaceRequiresExplicitInputThenDisplaysPersistedFacts() throws Exception {
    try (ActivityController<GtpInstallationQueryActivity> controller = Robolectric.buildActivity(GtpInstallationQueryActivity.class).setup()) {
      GtpInstallationQueryActivity activity = controller.get();
      View root = activity.getWindow().getDecorView();
      TextView output = find(root, "queryResult", TextView.class);
      assertEquals("", output.getText().toString()); // Creation does not auto-query a default user.
      File data = new File(activity.getApplicationInfo().dataDir);
      try (InstallationQueryStore.Mutation mutation = InstallationQueryStore.begin(data, 1, "sample.game")) {
        mutation.commit(new InstallationQueryStore.Facts(27, "1.27", 110001, true,
            Collections.singletonList(String.join("", Collections.nCopies(64, "d")))));
      }
      find(root, "virtualUserId", EditText.class).setText("1");
      find(root, "packageName", EditText.class).setText("sample.game");
      assertTrue(button(root).performClick());
      JSONObject shown = new JSONObject(output.getText().toString());
      assertEquals("installed", shown.getString("status"));
      assertEquals(27, shown.getJSONObject("record").getInt("versionCode"));
      assertNull(shadowOf(activity).getNextStartedActivity());
      assertNull(shadowOf(activity.getApplication()).getNextStartedService());
      System.out.println("ACTIVITY_SURFACE button=" + button(root).getText() + " output=" + output.getText());
    }
  }

  @Test public void rejectedSpace2NeverBecomesAContainerAction() throws Exception {
    try (ActivityController<GtpInstallationQueryActivity> controller = Robolectric.buildActivity(GtpInstallationQueryActivity.class).setup()) {
      GtpInstallationQueryActivity activity = controller.get();
      View root = activity.getWindow().getDecorView();
      find(root, "virtualUserId", EditText.class).setText("2");
      find(root, "packageName", EditText.class).setText("sample.game");
      assertTrue(button(root).performClick());
      assertEquals("rejected", new JSONObject(find(root, "queryResult", TextView.class).getText().toString()).getString("status"));
      assertNull(shadowOf(activity).getNextStartedActivity());
      assertNull(shadowOf(activity.getApplication()).getNextStartedService());
    }
  }
  @Test public void actualKotlinBackedSurfaceDisplaysEveryQueryOutcomeWithoutStartingAnything() throws Exception {
    try (ActivityController<GtpInstallationQueryActivity> controller = Robolectric.buildActivity(GtpInstallationQueryActivity.class).setup()) {
      GtpInstallationQueryActivity activity = controller.get();
      View root = activity.getWindow().getDecorView();
      EditText user = find(root, "virtualUserId", EditText.class);
      EditText pkg = find(root, "packageName", EditText.class);
      TextView output = find(root, "queryResult", TextView.class);
      File data = new File(activity.getApplicationInfo().dataDir);
      user.setText("1"); pkg.setText("sample.surface.query");
      assertTrue(button(root).performClick());
      assertEquals("unknown", new JSONObject(output.getText().toString()).getString("status"));
      try (InstallationQueryStore.Mutation writer = InstallationQueryStore.begin(data, 1, "sample.surface.query")) {
        assertTrue(button(root).performClick());
        assertEquals("busy", new JSONObject(output.getText().toString()).getString("status"));
        writer.commit(new InstallationQueryStore.Facts(41, "1.41", 110001, true,
            Collections.singletonList(String.join("", Collections.nCopies(64, "d")))));
      }
      assertTrue(button(root).performClick());
      assertEquals("installed", new JSONObject(output.getText().toString()).getString("status"));
      try (InstallationQueryStore.Mutation writer = InstallationQueryStore.begin(data, 1, "sample.surface.query")) { writer.commit(null); }
      assertTrue(button(root).performClick());
      assertEquals("not_installed", new JSONObject(output.getText().toString()).getString("status"));
      user.setText("2");
      assertTrue(button(root).performClick());
      assertEquals("rejected", new JSONObject(output.getText().toString()).getString("status"));
      assertNull(shadowOf(activity).getNextStartedActivity());
      assertNull(shadowOf(activity.getApplication()).getNextStartedService());
      System.out.println("KOTLIN_ACTIVITY_FIVE_OUTCOMES unknown,busy,installed,not_installed,rejected");
    }
  }
}
