package io.github.community.gtp.provider;

import java.util.Objects;

/** Immutable identity of one guest process incarnation. */
public final class GuestSessionRef {
  private final int virtualUserId;
  private final String packageName;
  private final String processName;
  private final String sessionId;
  private final long processGeneration;

  GuestSessionRef(
      int virtualUserId,
      String packageName,
      String processName,
      String sessionId,
      long processGeneration) {
    if (virtualUserId < 0) {
      throw new IllegalArgumentException("virtualUserId must be non-negative");
    }
    this.packageName = requireText(packageName, "packageName");
    this.processName = requireText(processName, "processName");
    this.sessionId = requireText(sessionId, "sessionId");
    if (processGeneration <= 0) {
      throw new IllegalArgumentException("processGeneration must be positive");
    }
    this.virtualUserId = virtualUserId;
    this.processGeneration = processGeneration;
  }

  public int virtualUserId() {
    return virtualUserId;
  }

  public String packageName() {
    return packageName;
  }

  public String processName() {
    return processName;
  }

  public String sessionId() {
    return sessionId;
  }

  public long processGeneration() {
    return processGeneration;
  }

  private static String requireText(String value, String name) {
    if (value == null || value.trim().isEmpty()) {
      throw new IllegalArgumentException(name + " must not be blank");
    }
    return value;
  }

  @Override
  public boolean equals(Object other) {
    if (this == other) return true;
    if (!(other instanceof GuestSessionRef)) return false;
    GuestSessionRef that = (GuestSessionRef) other;
    return virtualUserId == that.virtualUserId
        && processGeneration == that.processGeneration
        && packageName.equals(that.packageName)
        && processName.equals(that.processName)
        && sessionId.equals(that.sessionId);
  }

  @Override
  public int hashCode() {
    return Objects.hash(
        virtualUserId, packageName, processName, sessionId, processGeneration);
  }

  @Override
  public String toString() {
    return "GuestSessionRef{"
        + "virtualUserId="
        + virtualUserId
        + ", packageName='"
        + packageName
        + '\''
        + ", processName='"
        + processName
        + '\''
        + ", sessionId='"
        + sessionId
        + '\''
        + ", processGeneration="
        + processGeneration
        + '}';
  }
}
