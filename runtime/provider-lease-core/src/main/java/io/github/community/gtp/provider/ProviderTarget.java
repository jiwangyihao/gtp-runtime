package io.github.community.gtp.provider;

import java.util.Objects;

/** A registered Provider authority with a compile-time endpoint kind. */
public final class ProviderTarget<K extends ProviderKind> {
  private final K kind;
  private final String authority;

  private ProviderTarget(K kind, String authority) {
    if (kind == null) {
      throw new IllegalArgumentException("kind must not be null");
    }
    if (authority == null || authority.trim().isEmpty()) {
      throw new IllegalArgumentException("authority must not be blank");
    }
    this.kind = kind;
    this.authority = authority;
  }

  public static ProviderTarget<SystemProviderKind> system(String authority) {
    return new ProviderTarget<>(SystemProviderKind.INSTANCE, authority);
  }

  public static ProviderTarget<VirtualProviderKind> virtual(String authority) {
    return new ProviderTarget<>(VirtualProviderKind.INSTANCE, authority);
  }

  public K kind() {
    return kind;
  }

  public String authority() {
    return authority;
  }

  @Override
  public boolean equals(Object other) {
    if (this == other) return true;
    if (!(other instanceof ProviderTarget)) return false;
    ProviderTarget<?> that = (ProviderTarget<?>) other;
    return kind == that.kind && authority.equals(that.authority);
  }

  @Override
  public int hashCode() {
    return Objects.hash(System.identityHashCode(kind), authority);
  }

  @Override
  public String toString() {
    return "ProviderTarget{" + "kind=" + kind.id() + ", authority='" + authority + '\'' + '}';
  }
}
