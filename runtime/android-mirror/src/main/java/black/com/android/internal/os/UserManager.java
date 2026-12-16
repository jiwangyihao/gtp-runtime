package black.com.android.internal.os;

import android.os.IBinder;
import android.os.IInterface;
import top.niunaijun.blackreflection.annotation.BClassName;
import top.niunaijun.blackreflection.annotation.BField;
import top.niunaijun.blackreflection.annotation.BStaticMethod;

@BClassName("android.os.UserManager")
public interface UserManager {
  @BField
  IInterface mService();

  @BClassName("android.os.IUserManager$Stub")
  interface Stub {
    @BStaticMethod
    IInterface asInterface(IBinder IBinder0);
  }
}
