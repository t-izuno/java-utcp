package io.nncdevel.utcp.impl;

import static io.nncdevel.utcp.testsupport.TestTools.tool;
import static org.assertj.core.api.Assertions.assertThat;

import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.data.UtcpManual;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.spi.ToolSearchStrategy;
import io.nncdevel.utcp.testsupport.TestCallTemplate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TagAndDescriptionWordMatchStrategyTest {

    private final InMemToolRepository repository = new InMemToolRepository();
    private final TagAndDescriptionWordMatchStrategy strategy = new TagAndDescriptionWordMatchStrategy();

    private void save(Tool... tools) {
        repository.saveManual(TestCallTemplate.of("m", "test", null), UtcpManual.of(List.of(tools)));
    }

    private List<String> search(String query, int limit, List<String> tags) {
        return strategy.searchTools(repository, query, limit, tags).stream().map(Tool::name).toList();
    }

    @Test
    void tagMatchOutranksDescriptionMatch() {
        save(tool("m.desc", "Returns the weather forecast", List.of()), tool("m.tag", "Unrelated", List.of(
                "weather")));

        assertThat(search("weather", 0, null)).containsExactly("m.tag", "m.desc");
    }

    @Test
    void multiWordTagMatchesAsPhraseOrByAnyWord() {
        save(tool("m.none", "", List.of("geocoding")), tool("m.phrase", "", List.of("current weather")));

        assertThat(search("show current weather now", 0, null)).first().isEqualTo("m.phrase");
        assertThat(search("weather", 0, null)).first().isEqualTo("m.phrase");
    }

    @Test
    void tagMatchingIsCaseInsensitive() {
        save(tool("m.a", "", List.of()), tool("m.b", "", List.of("Weather")));

        assertThat(search("WEATHER today", 0, null)).first().isEqualTo("m.b");
    }

    @Test
    void eachMatchingTagCountsOnce() {
        save(tool("m.one", "", List.of("weather")), tool("m.two", "", List.of("weather", "forecast")));

        assertThat(search("weather forecast weather", 0, null)).containsExactly("m.two", "m.one");
    }

    @Test
    void descriptionWordsOfTwoCharactersOrLessAreIgnored() {
        save(tool("m.short", "go to it", List.of()), tool("m.long", "fetch city data", List.of()));

        assertThat(search("go to it city", 0, null)).containsExactly("m.long", "m.short");
    }

    @Test
    void descriptionWordsAreCountedOncePerDistinctWord() {
        save(tool("m.repeat", "city city city", List.of()), tool("m.two", "city weather", List.of()));

        assertThat(search("city weather", 0, null)).containsExactly("m.two", "m.repeat");
    }

    @Test
    void zeroScoreToolsAreKeptInRepositoryOrder() {
        save(tool("m.a", "alpha", List.of()), tool("m.b", "beta", List.of()), tool("m.c", "gamma", List.of()));

        assertThat(search("gamma", 0, null)).containsExactly("m.c", "m.a", "m.b");
    }

    @Test
    void nonAsciiWordsMatch() {
        save(tool("m.a", "", List.of()), tool("m.ja", "東京 の 天気", List.of("天気")));

        assertThat(search("天気 東京", 0, null)).first().isEqualTo("m.ja");
    }

    @Test
    void emptyTagsDoNotMatchEverything() {
        save(tool("m.empty", "", List.of("")), tool("m.real", "", List.of("x")));

        assertThat(search("x", 0, null)).containsExactly("m.real", "m.empty");
        assertThat(new TagAndDescriptionWordMatchStrategy().searchTools(repository, "zzz", 0, null)).hasSize(2);
    }

    @Test
    void limitCutsTheResultAndZeroOrNegativeMeansUnlimited() {
        save(tool("m.a", "", List.of("x")), tool("m.b", "", List.of()), tool("m.c", "", List.of()));

        assertThat(search("x", 2, null)).containsExactly("m.a", "m.b");
        assertThat(search("x", 0, null)).hasSize(3);
        assertThat(search("x", -1, null)).hasSize(3);
    }

    @Test
    void requiredTagsFilterCaseInsensitively() {
        save(tool("m.a", "", List.of("Weather")), tool("m.b", "", List.of("geo")), tool("m.c", "", List.of()));

        assertThat(search("", 0, List.of("WEATHER", "other"))).containsExactly("m.a");
        assertThat(search("", 0, List.of())).as("empty list means no filter").hasSize(3);
    }

    @Test
    void weightsChangeTheRanking() {
        save(tool("m.tag", "", List.of("weather")), tool("m.desc", "weather city lookup", List.of()));
        TagAndDescriptionWordMatchStrategy descriptionHeavy = new TagAndDescriptionWordMatchStrategy(1.0, 5.0);

        assertThat(descriptionHeavy.searchTools(repository, "weather city", 0, null)).extracting(Tool::name)
                .containsExactly("m.desc", "m.tag");
    }

    @Test
    void registeredWithDefaultsAndOptions() {
        UtcpRegistry registry = UtcpRegistry.of(new CorePlugin());

        ToolSearchStrategy defaults = registry.createToolSearchStrategy(Map.of("tool_search_strategy_type",
                "tag_and_description_word_match"));
        ToolSearchStrategy custom = registry.createToolSearchStrategy(Map.of("tool_search_strategy_type",
                "tag_and_description_word_match", "tag_weight", 2, "description_weight", 0.5));

        assertThat(defaults).isEqualTo(new TagAndDescriptionWordMatchStrategy(3.0, 1.0));
        assertThat(custom).isEqualTo(new TagAndDescriptionWordMatchStrategy(2.0, 0.5));
    }
}
