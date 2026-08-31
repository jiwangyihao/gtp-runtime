package io.github.community.gtp.provider;

/** System-framework Provider endpoint kind. */
public final class SystemProviderKind implements ProviderKind {
  public static final SystemProviderKind INSTANCE = new SystemProviderKind();

  private SystemProviderKind() {}

  @Override
  public String id() {
    return "system";
  }
}
