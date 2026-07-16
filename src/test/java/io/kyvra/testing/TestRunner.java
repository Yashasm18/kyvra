package io.kyvra.testing;

import java.lang.reflect.Method;

/**
 * A ~60-line test framework: instantiates each listed class, invokes every
 * {@code @Test} method reflectively, and reports a summary. Written from
 * scratch because Kyvra's constraint is zero external dependencies — even
 * for tests. (In a dependency-allowed project this would be JUnit 5.)
 */
public final class TestRunner {

    public static void main(String[] classNames) throws Exception {
        int passed = 0, failed = 0;
        long start = System.currentTimeMillis();

        for (String className : classNames) {
            Class<?> testClass = Class.forName(className);
            Object instance = testClass.getDeclaredConstructor().newInstance();
            for (Method method : testClass.getDeclaredMethods()) {
                if (!method.isAnnotationPresent(Test.class)) continue;
                String label = testClass.getSimpleName() + "." + method.getName();
                try {
                    method.invoke(instance);
                    System.out.println("  PASS  " + label);
                    passed++;
                } catch (Exception e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    System.out.println("  FAIL  " + label + "  ->  " + cause);
                    for (StackTraceElement frame : cause.getStackTrace()) {
                        if (frame.getClassName().startsWith("io.kyvra")) {
                            System.out.println("          at " + frame);
                        }
                    }
                    failed++;
                }
            }
        }

        long elapsed = System.currentTimeMillis() - start;
        System.out.printf("%n%d passed, %d failed (%.1fs)%n", passed, failed, elapsed / 1000.0);
        if (failed > 0) System.exit(1);
    }
}
