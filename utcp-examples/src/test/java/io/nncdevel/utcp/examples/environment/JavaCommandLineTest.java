package io.nncdevel.utcp.examples.environment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JavaCommandLineTest {

    @TempDir
    Path tempDir;

    @Test
    void javaExecutable_isBinJavaUnderJavaHome() {
        assertThat(JavaCommandLine.javaExecutable()).isEqualTo(Path.of(System.getProperty("java.home"), "bin", "java")
                .toString());
    }

    @Test
    void classPath_loadedByTheApplicationClassLoader_isTheJavaClassPathProperty() {
        assertThat(JavaCommandLine.classPath()).isEqualTo(System.getProperty("java.class.path"));
    }

    @Test
    void classPath_loadedByAUrlClassLoader_isItsUrlsAsFilePaths() throws Exception {
        URL classes = classesUrl();
        try (URLClassLoader loader = new URLClassLoader(new URL[]{classes, tempDir.toUri().toURL()},
                ClassLoader.getPlatformClassLoader())) {
            assertThat(classPathSeenFrom(loader)).isEqualTo(Path.of(classes.toURI()) + File.pathSeparator + tempDir);
        }
    }

    @Test
    void classPath_loadedByAUrlClassLoaderWithAUrlThatIsNotAValidUri_failsNamingTheEntry() throws Exception {
        URL unescaped = URL.of(URI.create("x-test:/class%20path/"), new UnescapedUrlHandler("x-test:/class path/"));
        try (URLClassLoader loader = new URLClassLoader(new URL[]{classesUrl(), unescaped},
                ClassLoader.getPlatformClassLoader())) {
            assertThatThrownBy(() -> classPathSeenFrom(loader))
                    .isInstanceOf(InvocationTargetException.class)
                    .cause()
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("The class path entry x-test:/class path/ is not a valid URI");
        }
    }

    private static URL classesUrl() {
        return JavaCommandLine.class.getProtectionDomain().getCodeSource().getLocation();
    }

    /** Runs {@link JavaCommandLine#classPath()} of a copy of the class defined by the given loader. */
    private static Object classPathSeenFrom(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> isolated = loader.loadClass(JavaCommandLine.class.getName());
        assertThat(isolated.getClassLoader()).isSameAs(loader);
        return isolated.getMethod("classPath").invoke(null);
    }

    /**
     * Gives URLs an external form with an unescaped space, as {@code File.toURL()} produces for a class loader built by
     * an older tool. The JDK refuses a handler for the {@code file} protocol, so the URLs use a protocol of their own.
     */
    private static final class UnescapedUrlHandler extends URLStreamHandler {

        private final String externalForm;

        UnescapedUrlHandler(String externalForm) {
            this.externalForm = externalForm;
        }

        @Override
        protected URLConnection openConnection(URL url) throws IOException {
            throw new IOException("Not opened in this test: " + url);
        }

        @Override
        protected String toExternalForm(URL url) {
            return externalForm;
        }
    }
}
