package io.nncdevel.utcp.architecture.fixture.coding;

import java.util.ArrayList;
import java.util.List;

/** Classes for the Utils rules. */
public final class UtilsFixtures {

    private UtilsFixtures() {
    }

    /** Allowed: final, static methods only, immutable constants, private constructor. */
    public static final class GoodUtils {
        public static final int LIMIT = 3;
        public static final String PREFIX = "p";

        private GoodUtils() {
        }

        public static String prefixed(String s) {
            return PREFIX + s;
        }
    }

    /** Allowed: an enum without constants as a utility class; javac adds a static array of its constants. */
    public enum EnumUtils {
        ;

        public static String prefixed(String s) {
            return GoodUtils.PREFIX + s;
        }
    }

    /** Violation: non-static method. */
    public static final class NonStaticMethodUtils {
        private NonStaticMethodUtils() {
        }

        public String twice(String s) {
            return s + s;
        }
    }

    /** Violation: instance field. */
    public static final class InstanceFieldUtils {
        final int base = 1;

        private InstanceFieldUtils() {
        }
    }

    /** Violation: mutable static state, both non-final and a final collection. */
    public static final class MutableStaticUtils {
        static int calls;
        static final List<String> SEEN = new ArrayList<>();

        private MutableStaticUtils() {
        }
    }

    /** Violation: public constructor. */
    public static final class PublicConstructorUtils {
        public PublicConstructorUtils() {
        }
    }

    /** Violation: implicit default constructor. */
    public static final class ImplicitConstructorUtils {
    }

    /** Violation: not final. */
    public static class NonFinalUtils {
        private NonFinalUtils() {
        }
    }
}
