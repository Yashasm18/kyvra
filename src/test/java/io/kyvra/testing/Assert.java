package io.kyvra.testing;

import java.util.Objects;

/** Minimal assertion helpers for the zero-dependency test harness. */
public final class Assert {

    private Assert() {}

    public static void assertEquals(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }

    public static void assertTrue(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void assertFalse(boolean condition, String message) {
        if (condition) throw new AssertionError(message);
    }

    public static void assertNull(Object value) {
        if (value != null) throw new AssertionError("expected null but was <" + value + ">");
    }

    public static void assertNotNull(Object value) {
        if (value == null) throw new AssertionError("expected non-null");
    }
}
