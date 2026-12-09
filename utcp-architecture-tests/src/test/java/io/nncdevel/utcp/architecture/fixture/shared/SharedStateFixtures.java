package io.nncdevel.utcp.architecture.fixture.shared;

import java.util.AbstractList;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

/** Classes for the shared-state rules, one per required case. */
public final class SharedStateFixtures {

    private SharedStateFixtures() {
    }

    /** Violation: non-final instance field in a shared instance. */
    public static final class NonFinalInstanceField implements SharedService {
        int requestCount;
    }

    /** Violation: non-final static field in a target class. */
    public static final class NonFinalStaticField implements SharedService {
        static int instances;
    }

    /** A base class that holds a non-final field. */
    public static class MutableBase {
        protected String lastUser = "";
    }

    /** Violation: inherited non-final field. */
    public static final class InheritsNonFinalField extends MutableBase implements SharedService {
    }

    /** Violation: final Map without an exception. */
    public static final class FinalMap implements SharedService {
        final Map<String, String> byUser = new HashMap<>();
    }

    /** Violation: final Collection without an exception. */
    public static final class FinalCollection implements SharedService {
        final Collection<String> seen = new ArrayList<>();
    }

    /** Violation: final AtomicLong without an exception. */
    public static final class FinalAtomicLong implements SharedService {
        final AtomicLong counter = new AtomicLong();
    }

    /** Violation: final project cache without an exception. */
    public static final class FinalCache implements SharedService {
        final FixtureCache cache = new FixtureCache() {
        };
    }

    /** Boundary: final array. */
    public static final class FinalArray implements SharedService {
        final String[] lastArgs = new String[1];
    }

    /** Boundary: final Queue. */
    public static final class FinalQueue implements SharedService {
        final Queue<String> pending = new ConcurrentLinkedQueue<>();
    }

    /** Boundary: final Deque. */
    public static final class FinalDeque implements SharedService {
        final Deque<String> history = new ArrayDeque<>();
    }

    /** Boundary: final ThreadLocal. */
    public static final class FinalThreadLocal implements SharedService {
        final ThreadLocal<String> currentUser = new ThreadLocal<>();
    }

    /** Boundary: final lock. */
    public static final class FinalLock implements SharedService {
        final ReentrantLock lock = new ReentrantLock();
    }

    /** Violation: empty reason. */
    public static final class EmptyReason implements SharedService {
        @Exempt(reason = "")
        final Map<String, String> table = new HashMap<>();
    }

    /** Violation: whitespace-only reason. */
    public static final class BlankReason implements SharedService {
        @Exempt(reason = "   ")
        final Map<String, String> table = new HashMap<>();
    }

    /** Allowed: a final dependency set through the constructor. */
    public static final class FinalDependency implements SharedService {
        final SharedService delegate;

        public FinalDependency(SharedService delegate) {
            this.delegate = delegate;
        }
    }

    /** Allowed: static final primitive and String constants. */
    public static final class StaticConstants implements SharedService {
        static final int LIMIT = 10;
        static final String NAME = "fixture";
    }

    /** Allowed: candidate type and non-final field with a valid reason. */
    public static final class ExemptWithReason implements SharedService {
        @Exempt(reason = "Counter common to all requests; concurrent updates guaranteed by AtomicLong")
        final AtomicLong total = new AtomicLong();

        @Exempt(reason = "Written once on start-up before the instance is published; volatile for visibility")
        volatile int generation;
    }

    /** Target: a hand-written singleton is shared without implementing a shared type; its counter is a violation. */
    public static final class ManualSingleton {
        static final ManualSingleton INSTANCE = new ManualSingleton();
        int counter;
    }

    /** Not a target: an object created per call may hold state. */
    public static final class PerCallObject {
        int counter;
        final Map<String, String> scratch = new HashMap<>();
    }

    /** Not a target: a value type keeps a constant instance in a static field, but its equality marks it as a value. */
    public record ValueWithConstant(Map<String, String> values) {
        static final ValueWithConstant EMPTY = new ValueWithConstant(Map.of());
    }

    /** Violation: the exception annotation has no reason element. */
    public static final class ExemptWithoutReasonElement implements SharedService {
        @ExemptWithoutReason
        final Map<String, String> table = new HashMap<>();
    }

    /** Not inspected: javac adds a static array of the constants to an enum singleton. */
    public enum EnumSingleton implements SharedService {
        INSTANCE
    }

    /** Not inspected: a JDK superclass owns its fields, such as the modification count of AbstractList. */
    public static final class ExtendsJdkClass extends AbstractList<String> implements SharedService {
        @Override
        public String get(int index) {
            throw new IndexOutOfBoundsException(index);
        }

        @Override
        public int size() {
            return 0;
        }
    }
}
