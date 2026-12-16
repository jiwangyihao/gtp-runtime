package com.hello.sandbox.entity.pm;

import android.os.Parcel;
import android.os.Parcelable;
import io.github.community.gtp.runtime.TargetInstallationInfo;
import java.util.ArrayList;

/** Persisted installation facts for one (virtualUserId, packageName) record. */
public final class PackageInstallation implements Parcelable {
  public int userId;
  public String packageName;
  public int versionCode;
  public String versionName;
  public ArrayList<String> signatureSha256 = new ArrayList<>();
  public String baseCodePath;
  public ArrayList<String> splitNames = new ArrayList<>();
  public ArrayList<String> splitCodePaths = new ArrayList<>();
  public String initiatingPackageName;
  public String originatingPackageName;
  public String installingPackageName;
  public int virtualUid;
  public String dataDir;
  public String nativeLibraryDir;
  public String resourcePath;
  public String gameProfileRef;
  public int installFlags;
  public boolean officialHookEnabled;
  public String installationOrigin;

  public PackageInstallation() {}

  public TargetInstallationInfo toTranslationTarget(String processName) {
    return new TargetInstallationInfo(userId, packageName, processName, versionCode, versionName,
        signatureSha256, baseCodePath, splitCodePaths, nativeLibraryDir);
  }

  private PackageInstallation(Parcel in) {
    userId = in.readInt();
    packageName = in.readString();
    versionCode = in.readInt();
    versionName = in.readString();
    in.readStringList(signatureSha256);
    baseCodePath = in.readString();
    in.readStringList(splitNames);
    in.readStringList(splitCodePaths);
    initiatingPackageName = in.readString();
    originatingPackageName = in.readString();
    installingPackageName = in.readString();
    virtualUid = in.readInt();
    dataDir = in.readString();
    nativeLibraryDir = in.readString();
    resourcePath = in.readString();
    gameProfileRef = in.readString();
    installFlags = in.readInt();
    if (in.dataAvail() > 0) officialHookEnabled = in.readByte() != 0;
    if (in.dataAvail() > 0) installationOrigin = in.readString();
  }

  @Override
  public void writeToParcel(Parcel dest, int flags) {
    dest.writeInt(userId);
    dest.writeString(packageName);
    dest.writeInt(versionCode);
    dest.writeString(versionName);
    dest.writeStringList(signatureSha256);
    dest.writeString(baseCodePath);
    dest.writeStringList(splitNames);
    dest.writeStringList(splitCodePaths);
    dest.writeString(initiatingPackageName);
    dest.writeString(originatingPackageName);
    dest.writeString(installingPackageName);
    dest.writeInt(virtualUid);
    dest.writeString(dataDir);
    dest.writeString(nativeLibraryDir);
    dest.writeString(resourcePath);
    dest.writeString(gameProfileRef);
    dest.writeInt(installFlags);
    dest.writeByte(officialHookEnabled ? (byte) 1 : (byte) 0);
    dest.writeString(installationOrigin);
  }

  @Override
  public int describeContents() {
    return 0;
  }

  public static final Creator<PackageInstallation> CREATOR =
      new Creator<PackageInstallation>() {
        @Override
        public PackageInstallation createFromParcel(Parcel source) {
          return new PackageInstallation(source);
        }

        @Override
        public PackageInstallation[] newArray(int size) {
          return new PackageInstallation[size];
        }
      };
}
