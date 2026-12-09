package io.nncdevel.utcp.websocket;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class QueryPairsTest {

    @ParameterizedTest
    @ValueSource(strings = {"", "a", "&", "&&", "a&b", "&a&", "a&&b", "a=1&b=2", "ä=ü&", "=&="})
    void queryPairs_splitsAtEveryAmpersandAndKeepsEmptyPairs(String query) {
        List<String> pairs = WebSocketConnector.queryPairs(query);

        assertThat(pairs).isEqualTo(Arrays.asList(query.split("&", -1)));
        assertThat(String.join("&", pairs)).isEqualTo(query);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "a", "=", "a=", "=b", "a=b", "a=b=c", "==", "ä=ü", "%3D=x"})
    void parameterName_returnsTheTextBeforeTheFirstEqualsSign(String pair) {
        assertThat(WebSocketConnector.parameterName(pair)).isEqualTo(pair.split("=", 2)[0]);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "a", "abc"})
    void parameterName_withoutEqualsSign_returnsThePair(String pair) {
        assertThat(WebSocketConnector.parameterName(pair)).isEqualTo(pair);
    }
}
