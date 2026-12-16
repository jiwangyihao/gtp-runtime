package com.hello.sandbox.entity.pm;

import android.os.Parcel;
import android.os.Parcelable;
import java.util.ArrayList;
import java.util.Collection;

/** Complete input for one virtual-user package installation transaction. */
public final class PackageInstallRequest implements Parcelable {
  public int userId;
  public String baseCodePath;
  public ArrayList<String> splitCodePaths = new ArrayList<>();
  public InstallOption option;
  public String initiatingPackageName;
  public String originatingPackageName;
  public String installingPackageName;
  public String gameProfileRef;
  public String installationOrigin;

  public PackageInstallRequest() {}

  public PackageInstallRequest(int userId, String baseCodePath, InstallOption option) {
    this.userId = userId;
    this.baseCodePath = baseCodePath;
    this.option = option;
  }

  public PackageInstallRequest setSplitCodePaths(Collection<String> paths) {
    splitCodePaths.clear();
    if (paths != null) {
      splitCodePaths.addAll(paths);
    }
    return this;
  }

  public PackageInstallRequest setInstallSource(
      String initiatingPackageName,
      String originatingPackageName,
      String installingPackageName) {
    this.initiatingPackageName = initiatingPackageName;
    this.originatingPackageName = originatingPackageName;
    this.installingPackageName = installingPackageName;
    return this;
  }

  public PackageInstallRequest setGameProfileRef(String gameProfileRef) {
    this.gameProfileRef = gameProfileRef;
    return this;
  }

  public PackageInstallRequest setInstallationOrigin(String installationOrigin) {
    this.installationOrigin = installationOrigin;
    return this;
  }

  private PackageInstallRequest(Parcel in) {
    userId = in.readInt();
    baseCodePath = in.readString();
    in.readStringList(splitCodePaths);
    option = in.readParcelable(InstallOption.class.getClassLoader());
    initiatingPackageName = in.readString();
    originatingPackageName = in.readString();
    installingPackageName = in.readString();
    gameProfileRef = in.readString();
    if (in.dataAvail() > 0) installationOrigin = in.readString();
  }

  @Override
  public void writeToParcel(Parcel dest, int flags) {
    dest.writeInt(userId);
    dest.writeString(baseCodePath);
    dest.writeStringList(splitCodePaths);
    dest.writeParcelable(option, flags);
    dest.writeString(initiatingPackageName);
    dest.writeString(originatingPackageName);
    dest.writeString(installingPackageName);
    dest.writeString(gameProfileRef);
    dest.writeString(installationOrigin);
  }

  @Override
  public int describeContents() {
    return 0;
  }

  public static final Creator<PackageInstallRequest> CREATOR =
      new Creator<PackageInstallRequest>() {
        @Override
        public PackageInstallRequest createFromParcel(Parcel source) {
          return new PackageInstallRequest(source);
        }

        @Override
        public PackageInstallRequest[] newArray(int size) {
          return new PackageInstallRequest[size];
        }
      };
}
