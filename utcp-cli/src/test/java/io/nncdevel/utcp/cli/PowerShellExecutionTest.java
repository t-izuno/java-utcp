package io.nncdevel.utcp.cli;

import static org.assertj.core.api.Assertions.assertThat;

import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.io.TempDir;

/** Runs PowerShell scripts; skipped unless {@code pwsh} is on the {@code PATH}. */
@EnabledIf("pwshAvailable")
class PowerShellExecutionTest {

    private static final UtcpClient CALLER = (UtcpClient) Proxy.newProxyInstance(
            PowerShellExecutionTest.class.getClassLoader(), new Class<?>[]{UtcpClient.class}, (proxy, method,
                    args) -> {
                throw new UnsupportedOperationException(method.getName());
            });

    @TempDir
    Path dir;

    static boolean pwshAvailable() {
        String path = System.getenv("PATH");
        if (path == null) {
            return false;
        }
        return java.util.regex.Pattern.compile(java.util.regex.Pattern.quote(File.pathSeparator))
                .splitAsStream(path)
                .anyMatch(entry -> Files.isExecutable(Path.of(entry, "pwsh")));
    }

    private Object call(List<CommandStep> steps, Map<String, ?> args) {
        CliCommunicationProtocol protocol = new CliCommunicationProtocol(UtcpRegistry.of(new CliPlugin()),
                new PowerShellDialect("pwsh"), Duration.ofSeconds(60), 1 << 20, System::getenv);
        return protocol.callTool(CALLER, "tools.t", args, CliCallTemplate.of("tools", steps));
    }

    @Test
    void argumentsAreNotExecutedAndStatePersists() {
        Path marker = dir.resolve("pwned");
        String payload = "\"; New-Item " + marker + "; \"";
        Object result = call(List.of(CommandStep.of("Set-Location \"UTCP_ARG_dir_UTCP_END\""),
                CommandStep.of("Write-Output \"$((Get-Location).Path) UTCP_ARG_x_UTCP_END\"")),
                Map.of("dir", dir
                        .toString(), "x", payload));
        assertThat(marker).doesNotExist();
        assertThat(result).asString().endsWith(payload);
    }
}
