package com.hello.sandbox.core.system.pm;

import android.os.Parcel;
import android.os.Parcelable;

/** Created by Milk on 4/27/21. * ∧＿∧ (`･ω･∥ 丶　つ０ しーＪ 此处无Bug */
public class BPackageUserState implements Parcelable {
  public boolean installed;
  public boolean stopped;
  public boolean hidden;
  public int virtualUid = -1;
  public String initiatingPackageName;
  public String originatingPackageName;
  public String installingPackageName;
  public String dataDir;
  public String nativeLibraryDir;
  public String resourcePath;
  public String gameProfileRef;
  public boolean officialHookEnabled;

  public BPackageUserState() {
    this.installed = false;
    this.stopped = true;
    this.hidden = false;
  }

  public static BPackageUserState create() {
    BPackageUserState state = new BPackageUserState();
    state.installed = true;
    return state;
  }

  @Override
  public int describeContents() {
    return 0;
  }

  @Override
  public void writeToParcel(Parcel dest, int flags) {
    dest.writeByte(this.installed ? (byte) 1 : (byte) 0);
    dest.writeByte(this.stopped ? (byte) 1 : (byte) 0);
    dest.writeByte(this.hidden ? (byte) 1 : (byte) 0);
    dest.writeInt(this.virtualUid);
    dest.writeString(this.initiatingPackageName);
    dest.writeString(this.originatingPackageName);
    dest.writeString(this.installingPackageName);
    dest.writeString(this.dataDir);
    dest.writeString(this.nativeLibraryDir);
    dest.writeString(this.resourcePath);
    dest.writeString(this.gameProfileRef);
  }

  protected BPackageUserState(Parcel in) {
    this.installed = in.readByte() != 0;
    this.stopped = in.readByte() != 0;
    this.hidden = in.readByte() != 0;
    if (in.dataAvail() > 0) {
      this.virtualUid = in.readInt();
      this.initiatingPackageName = in.readString();
      this.originatingPackageName = in.readString();
      this.installingPackageName = in.readString();
      this.dataDir = in.readString();
      this.nativeLibraryDir = in.readString();
      this.resourcePath = in.readString();
      this.gameProfileRef = in.readString();
      this.officialHookEnabled = false;
    }
  }

  public BPackageUserState(BPackageUserState state) {
    this.installed = state.installed;
    this.stopped = state.stopped;
    this.hidden = state.hidden;
    this.virtualUid = state.virtualUid;
    this.initiatingPackageName = state.initiatingPackageName;
    this.originatingPackageName = state.originatingPackageName;
    this.installingPackageName = state.installingPackageName;
    this.dataDir = state.dataDir;
    this.nativeLibraryDir = state.nativeLibraryDir;
    this.resourcePath = state.resourcePath;
    this.gameProfileRef = state.gameProfileRef;
    this.officialHookEnabled = state.officialHookEnabled;
  }

  public static final Parcelable.Creator<BPackageUserState> CREATOR =
      new Parcelable.Creator<BPackageUserState>() {
        @Override
        public BPackageUserState createFromParcel(Parcel source) {
          return new BPackageUserState(source);
        }

        @Override
        public BPackageUserState[] newArray(int size) {
          return new BPackageUserState[size];
        }
      };
}
