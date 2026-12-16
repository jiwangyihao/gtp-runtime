package com.hello.sandbox.entity.pm;

import android.os.Parcel;
import android.os.Parcelable;
import java.util.HashMap;
import java.util.Map;

/** Created by Milk on 5/2/21. * ∧＿∧ (`･ω･∥ 丶　つ０ しーＪ 此处无Bug */
public class XposedConfig implements Parcelable {
  public boolean enable;
  public Map<String, Boolean> moduleState = new HashMap<>();
  public Map<String, java.util.List<String>> moduleScopes = new HashMap<>();

  @Override
  public int describeContents() {
    return 0;
  }

  @Override
  public void writeToParcel(Parcel dest, int flags) {
    dest.writeByte(this.enable ? (byte) 1 : (byte) 0);
    dest.writeInt(this.moduleState.size());
    for (Map.Entry<String, Boolean> entry : this.moduleState.entrySet()) {
      dest.writeString(entry.getKey());
      dest.writeValue(entry.getValue());
    }
    dest.writeInt(1);
    dest.writeInt(moduleScopes.size());
    for (Map.Entry<String, java.util.List<String>> entry : moduleScopes.entrySet()) {
      dest.writeString(entry.getKey());
      dest.writeStringList(entry.getValue());
    }
  }

  public XposedConfig() {}

  public XposedConfig(Parcel in) {
    this.enable = in.readByte() != 0;
    int mModuleStateSize = in.readInt();
    this.moduleState = new HashMap<String, Boolean>(mModuleStateSize);
    for (int i = 0; i < mModuleStateSize; i++) {
      String key = in.readString();
      Boolean value = (Boolean) in.readValue(Boolean.class.getClassLoader());
      this.moduleState.put(key, value);
    }
    // Legacy enabled flags survive; an absent scope section injects nowhere.
    if (in.dataAvail() > 0) {
      if (in.readInt() != 1) throw new IllegalArgumentException("Unknown Xposed scope version");
      int count = in.readInt();
      if (count < 0 || count > 10000) throw new IllegalArgumentException("Invalid scope count");
      for (int i = 0; i < count; i++) {
        String key = in.readString();
        java.util.ArrayList<String> scopes = in.createStringArrayList();
        if (scopes == null) throw new IllegalArgumentException("Missing scope list");
        for (String scope : scopes) io.github.community.gtp.community.CommunityProtocol.scope(scope);
        moduleScopes.put(key, scopes);
      }
    }
  }

  public static final Parcelable.Creator<XposedConfig> CREATOR =
      new Parcelable.Creator<XposedConfig>() {
        @Override
        public XposedConfig createFromParcel(Parcel source) {
          return new XposedConfig(source);
        }

        @Override
        public XposedConfig[] newArray(int size) {
          return new XposedConfig[size];
        }
      };
}
