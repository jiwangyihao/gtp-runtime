package io.github.community.gtp.host;

/** Only manifest-owned server and numbered guest processes bootstrap before provider creation. */
public final class ContainerProcesses {
  private ContainerProcesses() {}

  public static boolean needsEarlyAttach(String host, String process, String serviceSuffix, int slots) {
    if (process.equals(host + serviceSuffix)) return true;
    String prefix = host + ":p";
    if (!process.startsWith(prefix)) return false;
    String slot = process.substring(prefix.length());
    if (slot.isEmpty() || slot.length() > 2 || (slot.length() > 1 && slot.charAt(0) == '0')) return false;
    int id = 0;
    for (int i = 0; i < slot.length(); i++) {
      char digit = slot.charAt(i);
      if (digit < '0' || digit > '9') return false;
      id = 10 * id + digit - '0';
    }
    return id < slots;
  }
}
