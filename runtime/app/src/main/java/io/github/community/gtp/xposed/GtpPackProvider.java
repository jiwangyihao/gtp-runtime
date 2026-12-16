package io.github.community.gtp.xposed;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;
import android.os.UserHandle;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import androidx.annotation.Keep;
import io.github.community.gtp.runtime.GtpPackStore;
import java.io.FileNotFoundException;
import java.util.List;
import org.json.JSONObject;

/**
 * Main-process, UID-verified ContentProvider that streams verified translation pack ZIPs via
 * zero-copy {@link ParcelFileDescriptor} passing and serves direct-mode assignment fallback queries
 * across Android SELinux isolation boundaries.
 */
@Keep
public final class GtpPackProvider extends ContentProvider {
  private static final String TAG = "GtpPackProvider";
  public static final String METHOD_GET_ASSIGNMENT = "getAssignment";
  public static final String KEY_ASSIGNMENT_JSON = "assignment_json";
  public static final String KEY_AUTHORIZED = "authorized";

  @Override
  public boolean onCreate() {
    return true;
  }

  private String[] requireCallerPackages(Context context) {
    int callingUid = Binder.getCallingUid();
    if (!Process.isApplicationUid(callingUid) || Process.isIsolatedUid(callingUid)
        || !Process.myUserHandle().equals(UserHandle.getUserHandleForUid(callingUid))) {
      throw new SecurityException("Not an application in the provider user");
    }
    // Run only the PackageManager visibility lookup as the provider. The store receives
    // the original Binder caller again, and no client-supplied package/UID is ever trusted.
    long token = Binder.clearCallingIdentity();
    String[] packages;
    try {
      packages = context.getPackageManager().getPackagesForUid(callingUid);
    } finally {
      Binder.restoreCallingIdentity(token);
    }
    if (packages == null || packages.length != 1) throw new SecurityException("Ambiguous caller UID");
    return packages;
  }

  @Override
  public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
    Context context = getContext();
    if (context == null) throw new FileNotFoundException("Provider context unavailable");
    if (!"r".equals(mode)) {
      throw new SecurityException("GtpPackProvider is read-only");
    }
    List<String> segments = uri == null ? null : uri.getPathSegments();
    if (segments == null || segments.size() != 2 || !"pack".equals(segments.get(0))) {
      throw new FileNotFoundException("Unsupported URI: " + uri);
    }
    String sha256 = segments.get(1);
    if (sha256 == null || !sha256.matches("[0-9a-f]{64}")) {
      throw new FileNotFoundException("Invalid pack digest");
    }
    String[] callerPackages = requireCallerPackages(context);
    try {
      ParcelFileDescriptor authorized =
          GtpPackStore.get(context).openAuthorizedPack(callerPackages, sha256);
      if (authorized == null) {
        throw new SecurityException("Pack not authorized for caller UID " + Binder.getCallingUid());
      }
      return authorized;
    } catch (SecurityException | FileNotFoundException error) {
      throw error;
    } catch (Exception error) {
      Log.w(TAG, "openFile failed for " + sha256 + ": " + error.getMessage());
      throw new FileNotFoundException("Failed to open authorized pack");
    }
  }

  @Override
  public Bundle call(String method, String arg, Bundle extras) {
    Context context = getContext();
    if (context == null) return null;
    if (!METHOD_GET_ASSIGNMENT.equals(method)) {
      throw new UnsupportedOperationException("Unsupported method: " + method);
    }
    String[] callerPackages = requireCallerPackages(context);
    Bundle reply = new Bundle();
    try {
      JSONObject assignment = GtpPackStore.get(context).resolveAuthorizedAssignment(callerPackages);
      if (assignment != null) {
        reply.putBoolean(KEY_AUTHORIZED, true);
        reply.putString(KEY_ASSIGNMENT_JSON, assignment.toString());
      } else {
        reply.putBoolean(KEY_AUTHORIZED, false);
        reply.putString(KEY_ASSIGNMENT_JSON, "");
      }
    } catch (Exception error) {
      Log.w(TAG, "getAssignment failed: " + error.getMessage());
      reply.putBoolean(KEY_AUTHORIZED, false);
      reply.putString(KEY_ASSIGNMENT_JSON, "");
    }
    return reply;
  }

  @Override
  public Cursor query(
      Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
    return null;
  }

  @Override
  public String getType(Uri uri) {
    return "application/zip";
  }

  @Override
  public Uri insert(Uri uri, ContentValues values) {
    throw new UnsupportedOperationException("GtpPackProvider is read-only");
  }

  @Override
  public int delete(Uri uri, String selection, String[] selectionArgs) {
    throw new UnsupportedOperationException("GtpPackProvider is read-only");
  }

  @Override
  public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
    throw new UnsupportedOperationException("GtpPackProvider is read-only");
  }
}
