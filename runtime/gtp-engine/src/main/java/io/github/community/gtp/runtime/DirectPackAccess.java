package io.github.community.gtp.runtime;

import org.json.JSONArray;
import org.json.JSONObject;

/** Direct grants belong to one ordinary application in the host's Android user. */
final class DirectPackAccess {
  private static final int PER_USER_RANGE = 100000;
  private DirectPackAccess() {}

  static boolean targetAllowed(int hostUid, int targetUid, String packageName, String[] uidPackages) {
    int appId = targetUid % PER_USER_RANGE;
    return hostUid >= 0 && targetUid >= 0 && hostUid / PER_USER_RANGE == targetUid / PER_USER_RANGE
        && appId >= 10000 && appId <= 19999 && packageName != null
        && uidPackages != null && uidPackages.length == 1 && packageName.equals(uidPackages[0]);
  }

  static String callerPackage(int hostUid, int callerUid, String[] presented, String[] resolved) {
    if (presented == null || presented.length != 1
        || !targetAllowed(hostUid, callerUid, presented[0], resolved)) return null;
    return presented[0];
  }

  static JSONObject enabledAssignment(JSONObject state, String packageName) throws Exception {
    JSONArray rows = state.optJSONArray("directAssignments");
    JSONObject found = null;
    if (rows == null) return null;
    for (int i = 0; i < rows.length(); i++) {
      JSONObject row = rows.getJSONObject(i);
      if (!packageName.equals(row.getString("packageName"))) continue;
      if (found != null) throw new IllegalArgumentException("重复直连模式游戏配置");
      found = row;
    }
    return found != null && found.optBoolean("enabled", false) ? found : null;
  }
}
