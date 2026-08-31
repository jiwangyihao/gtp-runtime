package io.github.community.gtp.provider;

import java.util.Objects;

/** Observed kernel identity at one end of a Provider transport. */
public final class KernelIdentity {
  public static final int INVALID_PID = -1;

  private final int uid;
  private final int pid;

  public KernelIdentity(int uid, int pid) {
    if (uid < 0) {
      throw new IllegalArgumentException("uid must be non-negative");
    }
    if (pid < INVALID_PID) {
      throw new IllegalArgumentException("pid must be -1 or non-negative");
    }
    this.uid = uid;
    this.pid = pid;
  }

  public int uid() {
    return uid;
  }

  public int pid() {
    return pid;
  }

  @Override
  public boolean equals(Object other) {
    if (this == other) return true;
    if (!(other instanceof KernelIdentity)) return false;
    KernelIdentity that = (KernelIdentity) other;
    return uid == that.uid && pid == that.pid;
  }

  @Override
  public int hashCode() {
    return Objects.hash(uid, pid);
  }

  @Override
  public String toString() {
    return "KernelIdentity{" + "uid=" + uid + ", pid=" + pid + '}';
  }
}
