package io.nncdevel.utcp.examples.environment;

import java.io.File;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Tells how to start a Java program of this module as a child process: the {@code java} executable of the running JVM
 * and the class path the samples were loaded from.
 *
 * <p>
 * The cli and mcp samples start their command and server this way, so that they run on the same JDK with the same
 * libraries as the sample, with no installation step.
 */
public final class JavaCommandLine {

    private JavaCommandLine() {
        throw new AssertionError("No instances");
    }

    /**
     * Returns the path of the {@code java} executable of the running JVM.
     *
     * @return the absolute path of {@code bin/java} under {@code java.home}
     */
    public static String javaExecutable() {
        return Path.of(System.getProperty("java.home"), "bin", "java").toString();
    }

    /**
     * Returns the class path of this module and its dependencies.
     *
     * <p>
     * When the samples were loaded by a {@link URLClassLoader}, as under {@code mvn exec:java}, its URLs are the class
     * path, because {@code java.class.path} then describes the launcher of the build tool. Otherwise, as with
     * {@code java -cp} where the application class loader is not a {@code URLClassLoader}, {@code java.class.path} is
     * used.
     *
     * @return the class path, entries separated by {@link File#pathSeparator}
     */
    public static String classPath() {
        ClassLoader loader = JavaCommandLine.class.getClassLoader();
        if (loader instanceof URLClassLoader urls) {
            List<String> entries = new ArrayList<>();
            for (URL url : urls.getURLs()) {
                entries.add(toPath(url));
            }
            return String.join(File.pathSeparator, entries);
        }
        return System.getProperty("java.class.path");
    }

    private static String toPath(URL url) {
        try {
            URI uri = url.toURI();
            return Path.of(uri).toString();
        } catch (URISyntaxException e) {
            throw new IllegalStateException("The class path entry " + url + " is not a valid URI", e);
        }
    }
}
