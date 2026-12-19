package com.hello.sandbox.utils;

import android.os.Build;
import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.CRC32;
import java.util.Enumeration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Created by Milk on 2/24/21. * ∧＿∧ (`･ω･∥ 丶　つ０ しーＪ 此处无Bug */
public class NativeUtils {
  public static final String TAG = "VirtualM";

  public static void copyNativeLib(File apk, File nativeLibDir) throws IOException {
    long startTime = System.currentTimeMillis();
    try (ZipFile zipfile = new ZipFile(apk.getAbsolutePath())) {
      if (zipfile.getEntry("AndroidManifest.xml") == null) throw new IOException("missing APK manifest");
      if (findAndCopyNativeLib(zipfile, Build.CPU_ABI, nativeLibDir)) {
        return;
      }

      findAndCopyNativeLib(zipfile, "armeabi", nativeLibDir);
    } finally {
      Log.d(TAG, "Done! +" + (System.currentTimeMillis() - startTime) + "ms");
    }
  }

  private static boolean findAndCopyNativeLib(ZipFile zipfile, String cpuArch, File nativeLibDir)
      throws IOException {
    Log.d(TAG, "Try to copy plugin's cup arch: " + cpuArch);
    boolean findLib = false;
    boolean findSo = false;
    byte buffer[] = null;
    String libPrefix = "lib/" + cpuArch + "/";
    ZipEntry entry;
    Enumeration e = zipfile.entries();

    while (e.hasMoreElements()) {
      entry = (ZipEntry) e.nextElement();
      String entryName = entry.getName();
      if (!findLib && !entryName.startsWith("lib/")) {
        continue;
      }
      findLib = true;
      if (!entryName.endsWith(".so") || !entryName.startsWith(libPrefix)) {
        continue;
      }

      if (buffer == null) {
        findSo = true;
        Log.d(TAG, "Found plugin's cup arch dir: " + cpuArch);
        buffer = new byte[8192];
      }

      String libName = entryName.substring(entryName.lastIndexOf('/') + 1);
      Log.d(TAG, "verify so " + libName);
      File libFile = new File(nativeLibDir, libName);
      if (entry.getSize() <= 0 || !libFile.createNewFile()) {
        throw new IOException("empty or duplicate native library: " + libName);
      }
      CRC32 checksum = new CRC32();
      try (InputStream input = zipfile.getInputStream(entry);
           FileOutputStream output = new FileOutputStream(libFile)) {
        int count;
        while ((count = input.read(buffer)) != -1) {
          output.write(buffer, 0, count);
          checksum.update(buffer, 0, count);
        }
        if (libFile.length() != entry.getSize() || checksum.getValue() != entry.getCrc()) {
          throw new IOException("invalid native library: " + libName);
        }
        output.getFD().sync();
      }
    }

    if (!findLib) {
      Log.d(TAG, "Fast skip all!");
      return true;
    }

    return findSo;
  }
}
