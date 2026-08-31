package com.hello.sandbox.provider;

import io.github.community.gtp.provider.DeliverySemantics;
import io.github.community.gtp.provider.ProviderRequest;
import java.lang.reflect.Method;

/** Immutable reflective IContentProvider invocation passed through the lease seam. */
final class AndroidProviderRequest implements ProviderRequest<Object> {
  static final class Payload {
    final Object receiver;
    final Method method;
    final Object[] arguments;

    Payload(Object receiver, Method method, Object[] arguments) {
      this.receiver = receiver;
      this.method = method;
      this.arguments = arguments;
    }
  }

  private final String name;
  private final DeliverySemantics semantics;
  private final Payload payload;

  AndroidProviderRequest(
      Object receiver, Method method, Object[] arguments, DeliverySemantics semantics) {
    if (receiver == null || method == null || semantics == null) {
      throw new IllegalArgumentException("request fields must not be null");
    }
    this.name = method.getName();
    this.semantics = semantics;
    this.payload = new Payload(receiver, method, arguments);
  }

  @Override
  public String name() {
    return name;
  }

  @Override
  public DeliverySemantics deliverySemantics() {
    return semantics;
  }

  @Override
  public Object payload() {
    return payload;
  }
}
