// SPDX-License-Identifier: GPL-3.0-only
package io.github.community.gtp.runtime;

import java.io.File;

/** Actual isolated JVM writer: halt exits without finally, shutdown hooks, commit, or close. */
public final class InstallationQueryWriterProcess {
  private static InstallationQueryStore.Mutation held;
  public static void main(String[] args) throws Exception {
    File data = new File(args[1]);
    int user = Integer.parseInt(args[2]);
    if ("read".equals(args[0])) {
      System.out.println("QUERY_RESULT " + InstallationQueryStore.query(data, user, args[3]));
      return;
    }
    held = InstallationQueryStore.begin(data, user, args[3]);
    System.out.println("WRITER_ACTIVE");
    System.out.flush();
    System.in.read(); // Parent uses a blocking lifecycle handshake, never a polling loop.
    Runtime.getRuntime().halt(0);
  }
}
