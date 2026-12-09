package io.nncdevel.utcp.architecture.fixture.coding;

/** Classes for the logging rules. */
public final class LoggingFixtures {

    private LoggingFixtures() {
    }

    /** Allowed: private static final logger. */
    public static final class GoodLogger {
        private static final System.Logger LOG = System.getLogger(GoodLogger.class.getName());

        void run() {
            LOG.log(System.Logger.Level.INFO, "x");
        }
    }

    /** Violation: public instance logger. */
    public static final class ExposedLogger {
        public final System.Logger log = System.getLogger(ExposedLogger.class.getName());
    }

    /** Violation: writes to System.out. */
    public static final class PrintsToStandardOut {
        void run() {
            System.out.println("x");
        }
    }

    /** Violation: uses java.util.logging. */
    public static final class UsesJavaUtilLogging {
        void run() {
            java.util.logging.Logger.getLogger("x").info("x");
        }
    }
}
