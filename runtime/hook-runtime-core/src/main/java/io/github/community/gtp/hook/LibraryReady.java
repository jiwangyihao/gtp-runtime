package io.github.community.gtp.hook;

import io.github.community.gtp.provider.GuestSessionRef;

/** Immutable linker observation owned by the GTP runtime, not by a substrate. */
public final class LibraryReady {
  private final GuestSessionRef session;
  private final LibraryKind kind;
  private final String path;
  private final String buildId;
  private final String sha256;
  private final long baseAddress;
  private final long sequence;

  public LibraryReady(
      GuestSessionRef session,
      LibraryKind kind,
      String path,
      String buildId,
      String sha256,
      long baseAddress,
      long sequence) {
    if (session == null) throw new IllegalArgumentException("session must not be null");
    if (kind == null) throw new IllegalArgumentException("kind must not be null");
    this.session = session;
    this.kind = kind;
    this.path = requireText(path, "path");
    this.buildId = requireText(buildId, "buildId");
    this.sha256 = requireText(sha256, "sha256");
    if (baseAddress <= 0) throw new IllegalArgumentException("baseAddress must be positive");
    if (sequence <= 0) throw new IllegalArgumentException("sequence must be positive");
    this.baseAddress = baseAddress;
    this.sequence = sequence;
  }

  public GuestSessionRef session() { return session; }
  public LibraryKind kind() { return kind; }
  public String path() { return path; }
  public String buildId() { return buildId; }
  public String sha256() { return sha256; }
  public long baseAddress() { return baseAddress; }
  public long sequence() { return sequence; }

  private static String requireText(String value, String name) {
    if (value == null || value.trim().isEmpty()) {
      throw new IllegalArgumentException(name + " must not be blank");
    }
    return value;
  }
}
