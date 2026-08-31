package io.github.community.gtp.provider;

/** GTP virtual/synthetic Provider endpoint kind. */
public final class VirtualProviderKind implements ProviderKind {
  public static final VirtualProviderKind INSTANCE = new VirtualProviderKind();

  private VirtualProviderKind() {}

  @Override
  public String id() {
    return "virtual";
  }
}
