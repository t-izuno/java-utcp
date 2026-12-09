package io.nncdevel.utcp.impl;

import static io.nncdevel.utcp.testsupport.TestTools.tool;
import static org.assertj.core.api.Assertions.assertThat;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.data.UtcpManual;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.spi.ConcurrentToolRepository;
import io.nncdevel.utcp.testsupport.TestCallTemplate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

class InMemToolRepositoryTest {

    private final InMemToolRepository repository = new InMemToolRepository();

    private static CallTemplate manual(String name) {
        return TestCallTemplate.of(name, "test", null);
    }

    @Test
    void savedManualIsReadableThroughEveryAccessor() {
        CallTemplate template = manual("weather");
        UtcpManual manual = UtcpManual.of(List.of(tool("weather.now"), tool("weather.forecast")));

        repository.saveManual(template, manual);

        assertThat(repository.getManual("weather")).contains(manual);
        assertThat(repository.getManualCallTemplate("weather")).contains(template);
        assertThat(repository.getToolsByManual("weather")).hasValueSatisfying(tools -> assertThat(tools).extracting(
                Tool::name).containsExactly("weather.now", "weather.forecast"));
        assertThat(repository.getTool("weather.now")).isPresent();
        assertThat(repository.getTools()).extracting(Tool::name).containsExactly("weather.now", "weather.forecast");
        assertThat(repository.getManuals()).containsExactly(manual);
        assertThat(repository.getManualCallTemplates()).containsExactly(template);
    }

    @Test
    void unknownNamesAreEmpty() {
        assertThat(repository.getManual("x")).isEmpty();
        assertThat(repository.getManualCallTemplate("x")).isEmpty();
        assertThat(repository.getToolsByManual("x")).isEmpty();
        assertThat(repository.getTool("x.y")).isEmpty();
        assertThat(repository.getTools()).isEmpty();
        assertThat(repository.getManuals()).isEmpty();
        assertThat(repository.getManualCallTemplates()).isEmpty();
    }

    @Test
    void savingAgainReplacesTheManualAndDropsItsOldTools() {
        repository.saveManual(manual("m"), UtcpManual.of(List.of(tool("m.old"), tool("m.kept"))));

        repository.saveManual(manual("m"), UtcpManual.of(List.of(tool("m.kept"), tool("m.new"))));

        assertThat(repository.getTools()).extracting(Tool::name).containsExactlyInAnyOrder("m.kept", "m.new");
        assertThat(repository.getManuals()).hasSize(1);
    }

    @Test
    void removeManualRemovesOnlyItsTools() {
        repository.saveManual(manual("a"), UtcpManual.of(List.of(tool("a.t"))));
        repository.saveManual(manual("b"), UtcpManual.of(List.of(tool("b.t"))));

        assertThat(repository.removeManual("a")).isTrue();
        assertThat(repository.removeManual("a")).isFalse();

        assertThat(repository.getTools()).extracting(Tool::name).containsExactly("b.t");
        assertThat(repository.getManualCallTemplate("a")).isEmpty();
        assertThat(repository.getManualCallTemplates()).extracting(CallTemplate::name).containsExactly("b");
    }

    @Test
    void removeToolAlsoRemovesItFromItsManual() {
        repository.saveManual(manual("a"), UtcpManual.of(List.of(tool("a.x"), tool("a.y"))));
        repository.saveManual(manual("b"), UtcpManual.of(List.of(tool("b.z"))));

        assertThat(repository.removeTool("a.x")).isTrue();
        assertThat(repository.removeTool("a.x")).isFalse();

        assertThat(repository.getTool("a.x")).isEmpty();
        assertThat(repository.getManual("a")).hasValueSatisfying(m -> assertThat(m.tools()).extracting(Tool::name)
                .containsExactly("a.y"));
        assertThat(repository.getManual("b")).hasValueSatisfying(m -> assertThat(m.tools()).hasSize(1));
    }

    @Test
    void listingsAreSnapshots() {
        repository.saveManual(manual("a"), UtcpManual.of(List.of(tool("a.x"))));
        List<Tool> before = repository.getTools();

        repository.removeManual("a");

        assertThat(before).hasSize(1);
    }

    @Test
    void concurrentSavesAndReadsStayConsistent() throws Exception {
        saveTwoToolManualsConcurrentlyWhileListingTools(50);

        assertThat(repository.getManuals()).hasSize(50);
        assertThat(repository.getTools()).hasSize(100);
    }

    /**
     * Saves manuals {@code m0..m(count-1)} with tools {@code a} and {@code b} on virtual threads, interleaved with
     * reads.
     */
    private void saveTwoToolManualsConcurrentlyWhileListingTools(int count) throws Exception {
        List<Future<?>> futures = new ArrayList<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < count; i++) {
                String name = "m" + i;
                futures.add(executor.submit(() -> repository.saveManual(manual(name), UtcpManual.of(List.of(tool(name
                        + ".a"), tool(name + ".b"))))));
                futures.add(executor.submit(repository::getTools));
            }
            for (Future<?> future : futures) {
                future.get();
            }
        }
    }

    @Test
    void corePluginRegistersTheInMemoryType() {
        ConcurrentToolRepository created = UtcpRegistry.of(new CorePlugin()).createToolRepository(Map.of(
                "tool_repository_type", "in_memory"));

        assertThat(created).isInstanceOf(InMemToolRepository.class);
    }
}
