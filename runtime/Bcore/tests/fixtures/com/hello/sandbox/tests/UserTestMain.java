package com.hello.sandbox.tests;

import org.junit.runner.*;
import org.junit.runner.notification.*;

/** Standalone listener keeps the exact executed case names in the local verification log. */
public final class UserTestMain {
  public static void main(String[] arguments) throws Exception {
    JUnitCore junit = new JUnitCore();
    junit.addListener(new RunListener() {
      @Override public void testStarted(Description test) {
        System.out.println("START " + test.getMethodName());
      }
      @Override public void testFailure(Failure failure) {
        System.out.println("FAIL " + failure.getDescription().getMethodName());
        System.out.println(failure.getTrace());
      }
      @Override public void testFinished(Description test) {
        System.out.println("EXECUTED " + test.getMethodName());
      }
    });
    Result result = junit.run(Class.forName(arguments[0]));
    System.out.println("Tests run: " + result.getRunCount() + ", failures: " + result.getFailureCount()
        + ", ignored: " + result.getIgnoreCount() + ", time: " + result.getRunTime() + " ms");
    System.exit(result.wasSuccessful() ? 0 : 1);
  }
}
