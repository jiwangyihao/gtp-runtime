package io.github.community.gtp.runtime;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.Signature;
import io.github.community.gtp.community.CommunityProtocol;
import io.github.community.gtp.hook.GameAdapterProfile;
import io.github.community.gtp.hook.InstalledEngineArtifacts;
import io.github.community.gtp.hook.SupportedEngineCatalog;
import java.io.File;
import java.util.ArrayList;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Substrate-neutral snapshot of the target game's installed APK set and signing identity.
 * Shared identically by Non-Root Bcore container sessions and Root/Xposed direct sessions.
 */
public final class TargetInstallationInfo {
  public final int userId;
  public final String packageName;
  public final String processName;
  public final int versionCode;
  public final String versionName;
  public final List<String> signatureSha256;
  public final String baseCodePath;
  public final List<String> splitCodePaths;
  public final String nativeLibraryDir;

  public TargetInstallationInfo(
      int userId,
      String packageName,
      String processName,
      int versionCode,
      String versionName,
      List<String> signatureSha256,
      String baseCodePath,
      List<String> splitCodePaths,
      String nativeLibraryDir) {
    this.userId = userId;
    this.packageName = packageName;
    this.processName = processName;
    this.versionCode = versionCode;
    this.versionName = versionName == null ? "" : versionName;
    this.signatureSha256 =
        signatureSha256 == null
            ? Collections.emptyList()
            : Collections.unmodifiableList(new ArrayList<>(signatureSha256));
    this.baseCodePath = baseCodePath == null ? "" : baseCodePath;
    this.splitCodePaths =
        splitCodePaths == null
            ? Collections.emptyList()
            : Collections.unmodifiableList(new ArrayList<>(splitCodePaths));
    this.nativeLibraryDir = nativeLibraryDir == null ? "" : nativeLibraryDir;
  }

  public static GameAdapterProfile declaredProfile(JSONObject target) throws Exception {
    JSONArray signatures = target.getJSONArray("signatureSha256");
    List<String> signers = new ArrayList<>(signatures.length());
    for (int i = 0; i < signatures.length(); i++) signers.add(signatures.getString(i));
    return SupportedEngineCatalog.profile(target.getString("engine"), target.getString("packageName"),
        signers, target.has("versionCode") ? target.getInt("versionCode") : null,
        target.optString("versionName", null), target.optString("buildId", null));
  }

  List<File> splits() {
    List<File> files = new ArrayList<>(splitCodePaths.size());
    for (String path : splitCodePaths) files.add(new File(path));
    return files;
  }

  File nativeDirectory() { return nativeLibraryDir.isEmpty() ? null : new File(nativeLibraryDir); }

  public GameAdapterProfile matchProfile(JSONObject target) throws Exception {
    GameAdapterProfile profile = declaredProfile(target);
    if (!profile.matchesInstall(packageName, versionCode, versionName, signatureSha256)) {
      throw new IllegalArgumentException("Installed game does not match pack target");
    }
    if (target.has("buildId") && !target.getString("buildId").equalsIgnoreCase(
        InstalledEngineArtifacts.readIl2CppBuildId(new File(baseCodePath), splits(), nativeDirectory()))) {
      throw new IllegalArgumentException("Installed IL2CPP build ID does not match pack target");
    }
    return profile;
  }

  public static TargetInstallationInfo fromAndroidPackageInfo(
      PackageInfo info, String processName) throws Exception {
    if (info == null || info.applicationInfo == null) {
      throw new IllegalArgumentException("PackageInfo or ApplicationInfo is null");
    }
    ApplicationInfo app = info.applicationInfo;
    Signature[] signers = info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners();
    List<String> certs = new ArrayList<>();
    if (signers != null) {
      for (Signature sig : signers) {
        if (sig != null) certs.add(CommunityProtocol.sha256(sig.toByteArray()));
      }
    }
    List<String> splits =
        app.splitSourceDirs == null
            ? Collections.emptyList()
            : Arrays.asList(app.splitSourceDirs);
    return new TargetInstallationInfo(
        // Android assigns 100000 UIDs per physical user (UserHandle.PER_USER_RANGE).
        // This is not the virtual space ID, nor a Binder authorization decision.
        app.uid / 100000,
        info.packageName,
        processName,
        Math.toIntExact(info.getLongVersionCode()),
        info.versionName,
        certs,
        app.sourceDir,
        splits,
        app.nativeLibraryDir);
  }
}
