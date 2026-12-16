package io.github.community.gtp.runtime;

import static org.junit.Assert.*;

import io.github.community.gtp.community.CommunityProtocol;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class DirectPackAccessTest {
  private static final String GAME = "example.Game";

  @Test public void authorizationIsBoundToAnOrdinaryApplicationInTheSameAndroidUser() {
    assertEquals(GAME, DirectPackAccess.callerPackage(10050, 10001, new String[]{GAME}, new String[]{GAME}));
    assertEquals(GAME, DirectPackAccess.callerPackage(210050, 210001, new String[]{GAME}, new String[]{GAME}));
    for (int uid : new int[]{-1, 0, 1000, 9999, 20001, 99001, 110001, 210001})
      assertNull("uid=" + uid, DirectPackAccess.callerPackage(10050, uid, new String[]{GAME}, new String[]{GAME}));
    assertNull(DirectPackAccess.callerPackage(210050, 10001, new String[]{GAME}, new String[]{GAME}));
  }

  @Test public void sharedUidCannotBorrowOnePackagesGrantEvenIfCallerPresentsOnlyThatPackage() {
    assertNull(DirectPackAccess.callerPackage(10050, 10001, new String[]{GAME}, new String[]{GAME, "example.Other"}));
    assertNull(DirectPackAccess.callerPackage(10050, 10001, new String[]{GAME, "example.Other"}, new String[]{GAME}));
    assertNull(DirectPackAccess.callerPackage(10050, 10001, new String[]{GAME}, new String[]{"example.Other"}));
    assertNull(DirectPackAccess.callerPackage(10050, 10001, new String[]{GAME}, null));
    assertNull(DirectPackAccess.callerPackage(10050, 10001, null, new String[]{GAME}));
    assertNull(DirectPackAccess.callerPackage(10050, 10001, new String[]{null}, new String[]{GAME}));
  }

  @Test public void resolutionNeverCreatesAssignmentsAndImmediatelyHonorsRevocation() throws Exception {
    JSONObject state = CommunityProtocol.emptyState();
    assertNull(DirectPackAccess.enabledAssignment(state, GAME));
    assertFalse(state.has("directAssignments"));
    JSONObject selected = new JSONObject().put("packageName", GAME).put("enabled", true)
        .put("packKeys", new JSONArray().put("selected-pin"));
    state.put("directAssignments", new JSONArray().put(selected));
    assertSame(selected, DirectPackAccess.enabledAssignment(state, GAME));
    assertNull(DirectPackAccess.enabledAssignment(state, "example.Other"));
    selected.put("enabled", false);
    assertNull(DirectPackAccess.enabledAssignment(state, GAME));
    assertEquals("selected-pin", selected.getJSONArray("packKeys").getString(0));
  }

  @Test public void ambiguousEnabledAndDisabledRowsAreRejectedInsteadOfPickingAnOrdering() throws Exception {
    JSONObject enabled = new JSONObject().put("packageName", GAME).put("enabled", true);
    JSONObject disabled = new JSONObject().put("packageName", GAME).put("enabled", false);
    for (JSONArray rows : new JSONArray[]{new JSONArray().put(enabled).put(disabled), new JSONArray().put(disabled).put(enabled)}) {
      JSONObject state = CommunityProtocol.emptyState().put("directAssignments", rows);
      assertThrows(IllegalArgumentException.class, () -> DirectPackAccess.enabledAssignment(state, GAME));
    }
  }

  @Test public void disabledDirectSelectionsStillProtectExactPinsUntilExplicitlyDeselected() throws Exception {
    JSONObject pin = new JSONObject().put("key", "selected-pin").put("type", "translation-pack");
    JSONObject state = CommunityProtocol.emptyState();
    state.getJSONArray("installed").put(pin);
    state.put("restoredPins", new JSONArray().put(new JSONObject(pin.toString())));
    JSONObject assignment = new JSONObject().put("packageName", GAME).put("enabled", false)
        .put("packKeys", new JSONArray().put("selected-pin"));
    state.put("directAssignments", new JSONArray().put(assignment));
    assertThrows(IllegalStateException.class, () -> CommunityProtocol.removeArtifactPin(state, "selected-pin"));
    assertSame(pin, state.getJSONArray("installed").getJSONObject(0));
    assertEquals("selected-pin", state.getJSONArray("restoredPins").getJSONObject(0).getString("key"));
    assignment.put("packKeys", new JSONArray());
    CommunityProtocol.removeArtifactPin(state, "selected-pin");
    assertEquals(0, state.getJSONArray("installed").length());
    assertEquals(0, state.getJSONArray("restoredPins").length());
  }
}
