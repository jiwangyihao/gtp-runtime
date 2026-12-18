package com.hello.sandbox.fake.frameworks;
import com.hello.sandbox.core.system.user.IBUserManagerService;
public abstract class BlackManager<T> {
  public static IBUserManagerService service;
  protected abstract String getServiceName();
  @SuppressWarnings("unchecked") public T getService() { return (T) service; }
}
