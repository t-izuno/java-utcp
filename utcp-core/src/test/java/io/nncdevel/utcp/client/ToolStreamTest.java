package io.nncdevel.utcp.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ToolStreamTest {

    private static List<Object> drain(ToolStream stream) {
        List<Object> values = new ArrayList<>();
        stream.forEachRemaining(values::add);
        return values;
    }

    @Test
    void listStreamReturnsValuesInOrder() {
        try (ToolStream stream = ToolStream.of(List.of("a", "b"))) {
            assertThat(drain(stream)).containsExactly("a", "b");
            assertThatThrownBy(stream::next).isInstanceOf(NoSuchElementException.class);
        }
    }

    @Test
    void closeRunsTheCallbackOnceAndEndsTheStream() {
        AtomicInteger closes = new AtomicInteger();
        ToolStream stream = ToolStream.of(List.of(1, 2).iterator(), closes::incrementAndGet);

        assertThat(stream.next()).isEqualTo(1);
        stream.close();
        stream.close();

        assertThat(closes).hasValue(1);
        assertThat(stream.hasNext()).isFalse();
    }

    @Test
    void mapAppliesTheFunctionLazilyAndClosesTheSource() {
        AtomicInteger closes = new AtomicInteger();
        AtomicInteger applied = new AtomicInteger();
        ToolStream mapped = ToolStream.of(List.of(1, 2).iterator(), closes::incrementAndGet).map(v -> {
            applied.incrementAndGet();
            return (Integer) v * 10;
        });

        assertThat(applied).hasValue(0);
        assertThat(mapped.next()).isEqualTo(10);
        assertThat(applied).hasValue(1);
        assertThat(mapped.hasNext()).isTrue();
        mapped.close();

        assertThat(closes).hasValue(1);
        assertThat(mapped.hasNext()).isFalse();
    }
}
