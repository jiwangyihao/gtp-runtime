package com.hello.sandbox.core.env;

import java.io.File;

/** Test-only paths. Every caller must bind an isolated TemporaryFolder before use. */
public final class BEnvironment {
  public static File root;
  public static File userInfo;
  public static File getUserInfoConf() { return userInfo; }
  public static File getUserDir(int id) { return new File(root, "users/" + id); }
  public static File getDeUserDir(int id) { return new File(root, "data/user_de/" + id); }
  public static File getExternalUserDir(int id) { return new File(root, "external/" + id); }
  public static File getCacheDir() { return new File(root, "cache"); }
}
