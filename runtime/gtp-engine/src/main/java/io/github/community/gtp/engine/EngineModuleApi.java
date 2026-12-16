package io.github.community.gtp.engine;

import androidx.annotation.Keep;

/** 游戏模块取得进程内 gtp_engine_api_v1 的入口；不是权限或安全边界。 */
@Keep
public final class EngineModuleApi {
  private EngineModuleApi() {}

  /** 地址仅在本进程有效；native 调用方须先核对 version 和 size。 */
  public static long pointer() {
    GtpEngineNative.load(null);
    return GtpEngineNative.engineModuleApiPointer();
  }
}
