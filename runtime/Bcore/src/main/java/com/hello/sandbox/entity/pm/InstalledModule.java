package com.hello.sandbox.entity.pm;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Parcel;
import android.os.Parcelable;
import com.hello.sandbox.SandBoxCore;
import com.hello.sandbox.core.system.user.BUserHandle;

/** Created by Milk on 5/2/21. * ∧＿∧ (`･ω･∥ 丶　つ０ しーＪ 此处无Bug */
public class InstalledModule implements Parcelable {
  public String packageName;
  public String name;
  public String desc;
  public String main;
  public boolean enable;
  public java.util.List<String> scope = new java.util.ArrayList<>();

  public InstalledModule() {}

  public ApplicationInfo getApplication() {
    return SandBoxCore.getBPackageManager()
        .getApplicationInfo(packageName, PackageManager.GET_META_DATA, BUserHandle.USER_XPOSED);
  }

  public PackageInfo getPackageInfo() {
    return SandBoxCore.getBPackageManager()
        .getPackageInfo(packageName, PackageManager.GET_META_DATA, BUserHandle.USER_XPOSED);
  }

  @Override
  public int describeContents() {
    return 0;
  }

  @Override
  public void writeToParcel(Parcel dest, int flags) {
    dest.writeString(this.packageName);
    dest.writeString(this.name);
    dest.writeString(this.desc);
    dest.writeString(this.main);
    dest.writeByte(this.enable ? (byte) 1 : (byte) 0);
    dest.writeStringList(scope);
  }

  protected InstalledModule(Parcel in) {
    this.packageName = in.readString();
    this.name = in.readString();
    this.desc = in.readString();
    this.main = in.readString();
    this.enable = in.readByte() != 0;
    scope = in.createStringArrayList();
    if (scope == null) scope = new java.util.ArrayList<>();
  }

  public static final Creator<InstalledModule> CREATOR =
      new Creator<InstalledModule>() {
        @Override
        public InstalledModule createFromParcel(Parcel source) {
          return new InstalledModule(source);
        }

        @Override
        public InstalledModule[] newArray(int size) {
          return new InstalledModule[size];
        }
      };
}
