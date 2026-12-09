package io.nncdevel.utcp.examples.environment;

import io.nncdevel.utcp.examples.stub.OpenWeatherStubServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * A started stub server and a root directory that holds copies of the definition files and a {@code .env} file whose
 * variables point the samples at the stub.
 */
public final class SampleFixture implements AutoCloseable {

    /** The API key the stub accepts and the {@code .env} file holds. */
    public static final String API_KEY = "sample-test-key";

    private final OpenWeatherStubServer stub;
    private final Path rootDir;

    private SampleFixture(OpenWeatherStubServer stub, Path rootDir) {
        this.stub = stub;
        this.rootDir = rootDir;
    }

    /**
     * Starts the stub and prepares the root directory.
     *
     * @param tempDir an empty directory that becomes the root directory
     * @return the fixture
     */
    public static SampleFixture start(Path tempDir) {
        OpenWeatherStubServer stub = new OpenWeatherStubServer(API_KEY);
        stub.start();
        try {
            Files.createDirectories(tempDir.resolve(SampleSetup.DEFINITIONS_DIRECTORY));
            Files.copy(Path.of(SampleSetup.MANUAL_FILE), tempDir.resolve(SampleSetup.MANUAL_FILE));
            Files.copy(Path.of(SampleSetup.OPENAPI_FILE), tempDir.resolve(SampleSetup.OPENAPI_FILE));
            Files.writeString(tempDir.resolve(SampleSetup.ENV_FILE), SampleSetup.API_KEY_VARIABLE + "=" + API_KEY
                    + "\n" + SampleSetup.BASE_URL_VARIABLE + "=" + stub.baseUrl() + "\n", StandardCharsets.UTF_8);
        } catch (IOException e) {
            stub.close();
            throw new UncheckedIOException(e);
        }
        return new SampleFixture(stub, tempDir);
    }

    /**
     * Returns the root directory.
     *
     * @return the root directory with the definition files and the {@code .env} file
     */
    public Path rootDir() {
        return rootDir;
    }

    /**
     * Returns the stub.
     *
     * @return the started stub
     */
    public OpenWeatherStubServer stub() {
        return stub;
    }

    /**
     * Returns variables that override the API key of the {@code .env} file with one the stub refuses.
     *
     * @return the variables
     */
    public static Map<String, String> wrongApiKey() {
        return Map.of(SampleSetup.API_KEY_VARIABLE, "wrong-key");
    }

    @Override
    public void close() {
        stub.close();
    }
}
