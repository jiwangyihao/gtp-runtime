package com.hello.sandbox.proxy.record;

import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.IBinder;
import com.hello.sandbox.utils.compat.BundleCompat;

/** Created by Milk on 4/1/21. * ∧＿∧ (`･ω･∥ 丶　つ０ しーＪ 此处无Bug */
public class ProxyServiceRecord {
  public Intent mServiceIntent;
  public ServiceInfo mServiceInfo;
  public IBinder mToken;
  public int mUserId;
  public int mStartId;
  public String mSenderPackageName;
  public int mSenderUserId;
  public String mSenderProcessName;
  public long mSenderGeneration;
  public int mSenderKernelUid;
  public int mSenderKernelPid;
  public IBinder mSenderProcessToken;
  public IBinder mConnectionToken;
  public long mTargetGeneration;

  public ProxyServiceRecord(
      Intent serviceIntent,
      ServiceInfo serviceInfo,
      IBinder token,
      int userId,
      int startId,
      int senderUserId,
      String senderPackageName,
      String senderProcessName,
      long senderGeneration,
      int senderKernelUid,
      int senderKernelPid,
      IBinder senderProcessToken,
      IBinder connectionToken,
      long targetGeneration) {
    mServiceIntent = serviceIntent;
    mServiceInfo = serviceInfo;
    mUserId = userId;
    mStartId = startId;
    mToken = token;
    mSenderUserId = senderUserId;
    mSenderPackageName = senderPackageName;
    mSenderProcessName = senderProcessName;
    mSenderGeneration = senderGeneration;
    mSenderKernelUid = senderKernelUid;
    mSenderKernelPid = senderKernelPid;
    mSenderProcessToken = senderProcessToken;
    mConnectionToken = connectionToken;
    mTargetGeneration = targetGeneration;
  }

  public static void saveStub(
      Intent shadow,
      Intent target,
      ServiceInfo serviceInfo,
      IBinder token,
      int userId,
      int startId,
      int senderUserId,
      String senderPackageName,
      String senderProcessName,
      long senderGeneration,
      int senderKernelUid,
      int senderKernelPid,
      IBinder senderProcessToken,
      IBinder connectionToken,
      long targetGeneration) {
    shadow.putExtra("_B_|_target_", target);
    shadow.putExtra("_B_|_service_info_", serviceInfo);
    shadow.putExtra("_B_|_user_id_", userId);
    shadow.putExtra("_B_|_start_id_", startId);
    shadow.putExtra("_B_|_sender_user_", senderUserId);
    shadow.putExtra("_B_|_sender_package_", senderPackageName);
    shadow.putExtra("_B_|_sender_process_", senderProcessName);
    shadow.putExtra("_B_|_sender_generation_", senderGeneration);
    shadow.putExtra("_B_|_sender_kernel_uid_", senderKernelUid);
    shadow.putExtra("_B_|_sender_kernel_pid_", senderKernelPid);
    shadow.putExtra("_B_|_target_generation_", targetGeneration);
    BundleCompat.putBinder(shadow, "_B_|_token_", token);
    BundleCompat.putBinder(shadow, "_B_|_sender_token_", senderProcessToken);
    BundleCompat.putBinder(shadow, "_B_|_connection_token_", connectionToken);
  }

  public static ProxyServiceRecord create(Intent intent) {
    Intent target = intent.getParcelableExtra("_B_|_target_");
    ServiceInfo serviceInfo = intent.getParcelableExtra("_B_|_service_info_");
    int userId = intent.getIntExtra("_B_|_user_id_", 0);
    int startId = intent.getIntExtra("_B_|_start_id_", 0);
    IBinder token = BundleCompat.getBinder(intent, "_B_|_token_");
    return new ProxyServiceRecord(
        target,
        serviceInfo,
        token,
        userId,
        startId,
        intent.getIntExtra("_B_|_sender_user_", -1),
        intent.getStringExtra("_B_|_sender_package_"),
        intent.getStringExtra("_B_|_sender_process_"),
        intent.getLongExtra("_B_|_sender_generation_", -1),
        intent.getIntExtra("_B_|_sender_kernel_uid_", -1),
        intent.getIntExtra("_B_|_sender_kernel_pid_", -1),
        BundleCompat.getBinder(intent, "_B_|_sender_token_"),
        BundleCompat.getBinder(intent, "_B_|_connection_token_"),
        intent.getLongExtra("_B_|_target_generation_", -1));
  }
}
