package io.github.community.gtp.hook;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Immutable installed-game identity supplied by the package manager fact source. */
public final class EngineTargetIdentity {
  private final String packageName;
  private final int versionCode;
  private final String versionName;
  private final List<String> signatureSha256;
  private final String gameProfileRef;
  private final String metadataSha256;

  public EngineTargetIdentity(
      String packageName,
      int versionCode,
      String versionName,
      List<String> signatureSha256,
      String gameProfileRef,
      String metadataSha256) {
    this.packageName = requireText(packageName, "packageName");
    if (versionCode <= 0) throw new IllegalArgumentException("versionCode must be positive");
    this.versionCode = versionCode;
    this.versionName = requireText(versionName, "versionName");
    if (signatureSha256 == null || signatureSha256.isEmpty()) {
      throw new IllegalArgumentException("signatureSha256 must not be empty");
    }
    ArrayList<String> signatures = new ArrayList<>();
    for (String signature : signatureSha256) {
      signatures.add(requireText(signature, "signatureSha256 entry"));
    }
    this.signatureSha256 = Collections.unmodifiableList(signatures);
    this.gameProfileRef = requireText(gameProfileRef, "gameProfileRef");
    this.metadataSha256 = requireText(metadataSha256, "metadataSha256");
  }

  public String packageName() { return packageName; }
  public int versionCode() { return versionCode; }
  public String versionName() { return versionName; }
  public List<String> signatureSha256() { return signatureSha256; }
  public String gameProfileRef() { return gameProfileRef; }
  public String metadataSha256() { return metadataSha256; }

  private static String requireText(String value, String name) {
    if (value == null || value.trim().isEmpty()) {
      throw new IllegalArgumentException(name + " must not be blank");
    }
    return value;
  }
}
