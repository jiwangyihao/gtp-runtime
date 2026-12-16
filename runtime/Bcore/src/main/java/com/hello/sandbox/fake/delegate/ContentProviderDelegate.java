package com.hello.sandbox.fake.delegate;

import android.content.pm.ProviderInfo;
import android.net.Uri;
import android.os.Build;
import android.os.IInterface;
import android.util.ArrayMap;
import black.android.app.BRActivityThread;
import black.android.app.BRActivityThreadProviderClientRecordJB;
import black.android.app.BRIActivityManagerContentProviderHolder;
import black.android.content.BRContentProviderHolderOreo;
import black.android.providers.BRSettingsContentProviderHolder;
import black.android.providers.BRSettingsGlobal;
import black.android.providers.BRSettingsNameValueCache;
import black.android.providers.BRSettingsNameValueCacheOreo;
import black.android.providers.BRSettingsSecure;
import black.android.providers.BRSettingsSystem;
import com.hello.sandbox.SandBoxCore;
import com.hello.sandbox.app.BActivityThread;
import com.hello.sandbox.utils.compat.BuildCompat;
import com.hello.sandbox.provider.SystemLeaseProviderStub;
import com.hello.sandbox.provider.VirtualLeaseProviderStub;
import java.lang.reflect.Proxy;

/** Created by Milk on 3/31/21. * ∧＿∧ (`･ω･∥ 丶　つ０ しーＪ 此处无Bug */
public class ContentProviderDelegate {
  public static final String TAG = "ContentProviderDelegate";

  public static void update(Object holder, String auth) {
    if (BActivityThread.getAppConfig() == null) return;
    IInterface iInterface;
    if (BuildCompat.isOreo()) {
      iInterface = BRContentProviderHolderOreo.get(holder).provider();
    } else {
      iInterface = BRIActivityManagerContentProviderHolder.get(holder).provider();
    }

    if (iInterface == null || iInterface instanceof Proxy) return;
    IInterface bContentProvider = wrap(auth, iInterface);
    if (BuildCompat.isOreo()) {
      BRContentProviderHolderOreo.get(holder)._set_provider(bContentProvider);
    } else {
      BRIActivityManagerContentProviderHolder.get(holder)._set_provider(bContentProvider);
    }
  }

  public static void init() {
    if (BActivityThread.getAppConfig() == null) return;
    clearSettingProvider();

    SandBoxCore.getContext()
        .getContentResolver()
        .call(Uri.parse("content://settings"), "", null, null);
    Object activityThread = SandBoxCore.mainThread();
    ArrayMap<Object, Object> map =
        (ArrayMap<Object, Object>) BRActivityThread.get(activityThread).mProviderMap();

    for (Object value : map.values()) {
      Object holder = BRActivityThreadProviderClientRecordJB.get(value).mHolder();
      if (holder == null) continue;
      ProviderInfo providerInfo = BRContentProviderHolderOreo.get(holder).info();
      if (providerInfo == null || providerInfo.authority == null) continue;
      String[] authorities = providerInfo.authority.split(";");
      if (authorities.length == 0 || authorities[0].isEmpty()) continue;

      IInterface iInterface = BRActivityThreadProviderClientRecordJB.get(value).mProvider();
      if (iInterface == null) continue;
      IInterface wrapped = iInterface instanceof Proxy ? iInterface : wrap(authorities[0], iInterface);
      BRActivityThreadProviderClientRecordJB.get(value)._set_mProvider(wrapped);
      // installProvider may return the retained holder rather than the incoming wrapper.
      BRContentProviderHolderOreo.get(holder)._set_provider(wrapped);
    }
    clearSettingProvider();
  }

  private static IInterface wrap(String authority, IInterface provider) {
    ProviderInfo virtualProvider =
        SandBoxCore.getBPackageManager()
            .resolveContentProvider(authority, 0, BActivityThread.getUserId());
    if (virtualProvider != null) {
      return new VirtualLeaseProviderStub(authority).wrapper(provider);
    }
    return new SystemLeaseProviderStub(authority).wrapper(provider);
  }

  public static void clearSettingProvider() {
    Object cache;
    cache = BRSettingsSystem.get().sNameValueCache();
    if (cache != null) {
      clearContentProvider(cache);
    }
    cache = BRSettingsSecure.get().sNameValueCache();
    if (cache != null) {
      clearContentProvider(cache);
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1
        && BRSettingsGlobal.getRealClass() != null) {
      cache = BRSettingsGlobal.get().sNameValueCache();
      if (cache != null) {
        clearContentProvider(cache);
      }
    }
  }

  private static void clearContentProvider(Object cache) {
    if (BuildCompat.isOreo()) {
      Object holder = BRSettingsNameValueCacheOreo.get(cache).mProviderHolder();
      if (holder != null) {
        BRSettingsContentProviderHolder.get(holder)._set_mContentProvider(null);
      }
    } else {
      BRSettingsNameValueCache.get(cache)._set_mContentProvider(null);
    }
  }
}
