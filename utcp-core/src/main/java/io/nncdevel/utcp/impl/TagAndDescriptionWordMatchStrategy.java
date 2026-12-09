package io.nncdevel.utcp.impl;

import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.spi.ConcurrentToolRepository;
import io.nncdevel.utcp.spi.ToolSearchStrategy;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * Ranks tools by how well their tags and description match the words of a query. Registered as the
 * {@code tag_and_description_word_match} search strategy type with the options {@code tag_weight} (default
 * {@value #DEFAULT_TAG_WEIGHT}) and {@code description_weight} (default {@value #DEFAULT_DESCRIPTION_WEIGHT}).
 *
 * <p>
 * Scoring, with words being the distinct runs of Unicode word characters ({@code \w+}) of the lower-cased text:
 * <ul>
 * <li>Each non-empty tag adds {@code tag_weight} at most once: when the lower-cased tag occurs anywhere in the
 * lower-cased query (so multi-word tags such as {@code "current weather"} match as a phrase), or when any word of the
 * tag is a query word.</li>
 * <li>Each distinct description word longer than two characters that is also a query word adds
 * {@code description_weight}. Short words such as "a" or "of" are ignored because they match almost everything.</li>
 * </ul>
 *
 * <p>
 * Tools with a score of zero are kept and ranked last, as the specification describes, so that a vague query still
 * lists the available tools. Tools with equal scores keep the repository order. When {@code anyOfTagsRequired} is
 * non-empty, only tools with at least one of those tags (compared case-insensitively) are considered; {@code null} or
 * an empty list means no tag filter, because an empty requirement cannot be meant to exclude every tool.
 *
 * @param tagWeight the score added per matching tag
 * @param descriptionWeight the score added per matching description word
 */
public record TagAndDescriptionWordMatchStrategy(double tagWeight, double descriptionWeight)
        implements
            ToolSearchStrategy {

    /** The value of {@code tool_search_strategy_type}. */
    public static final String TYPE = "tag_and_description_word_match";
    /** The default value of {@code tag_weight}. */
    public static final double DEFAULT_TAG_WEIGHT = 3.0;
    /** The default value of {@code description_weight}. */
    public static final double DEFAULT_DESCRIPTION_WEIGHT = 1.0;

    private static final Pattern WORD = Pattern.compile("\\w+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final int MIN_DESCRIPTION_WORD_LENGTH = 3;

    /** Creates the strategy with the default weights. */
    public TagAndDescriptionWordMatchStrategy() {
        this(DEFAULT_TAG_WEIGHT, DEFAULT_DESCRIPTION_WEIGHT);
    }

    @Override
    public List<Tool> searchTools(ConcurrentToolRepository toolRepository, String query, int limit,
            @Nullable List<String> anyOfTagsRequired) {
        String lowerQuery = query.toLowerCase(Locale.ROOT);
        Set<String> queryWords = words(lowerQuery);
        Set<String> requiredTags = anyOfTagsRequired == null
                ? Set.of()
                : anyOfTagsRequired.stream().map(
                        t -> t.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());

        List<Scored> scored = new ArrayList<>();
        for (Tool tool : toolRepository.getTools()) {
            if (requiredTags.isEmpty() || hasAnyTag(tool, requiredTags)) {
                scored.add(new Scored(tool, score(tool, lowerQuery, queryWords)));
            }
        }
        // List.sort is stable, so equal scores keep the repository order.
        scored.sort(Comparator.comparingDouble(Scored::score).reversed());
        return scored.stream().limit(limit > 0 ? limit : Long.MAX_VALUE).map(Scored::tool).toList();
    }

    private double score(Tool tool, String lowerQuery, Set<String> queryWords) {
        double score = 0;
        for (String tag : tool.tags()) {
            String lowerTag = tag.toLowerCase(Locale.ROOT);
            if (lowerTag.isEmpty()) {
                continue;
            }
            if (lowerQuery.contains(lowerTag) || words(lowerTag).stream().anyMatch(queryWords::contains)) {
                score += tagWeight;
            }
        }
        for (String word : words(tool.description().toLowerCase(Locale.ROOT))) {
            if (word.length() >= MIN_DESCRIPTION_WORD_LENGTH && queryWords.contains(word)) {
                score += descriptionWeight;
            }
        }
        return score;
    }

    private static boolean hasAnyTag(Tool tool, Set<String> lowerTags) {
        return tool.tags().stream().anyMatch(t -> lowerTags.contains(t.toLowerCase(Locale.ROOT)));
    }

    private static Set<String> words(String text) {
        Set<String> words = new LinkedHashSet<>();
        Matcher matcher = WORD.matcher(text);
        while (matcher.find()) {
            words.add(matcher.group());
        }
        return words;
    }

    private record Scored(Tool tool, double score) {
    }
}
