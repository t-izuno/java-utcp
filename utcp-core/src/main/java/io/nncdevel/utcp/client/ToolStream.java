package io.nncdevel.utcp.client;

import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;

/**
 * Results of a streaming tool call, delivered one by one. Close the stream to release the connection when the caller
 * stops reading early.
 */
public interface ToolStream extends Iterator<@Nullable Object>, AutoCloseable {

    @Override
    void close();

    /**
     * Returns a stream over already available values.
     *
     * @param values the values
     * @return the stream
     */
    static ToolStream of(List<?> values) {
        return of(values.iterator(), () -> {
        });
    }

    /**
     * Returns a stream backed by an iterator.
     *
     * @param iterator the source of values
     * @param onClose called once when the stream is closed
     * @return the stream
     */
    static ToolStream of(Iterator<?> iterator, Runnable onClose) {
        Objects.requireNonNull(iterator, "iterator");
        Objects.requireNonNull(onClose, "onClose");
        return new ToolStream() {
            private boolean closed;

            @Override
            public boolean hasNext() {
                return !closed && iterator.hasNext();
            }

            @Override
            public @Nullable Object next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                return iterator.next();
            }

            @Override
            public void close() {
                if (!closed) {
                    closed = true;
                    onClose.run();
                }
            }
        };
    }

    /**
     * Returns a stream that applies a function to every value of this stream.
     *
     * @param mapper the function
     * @return the mapped stream; closing it closes this stream
     */
    default ToolStream map(UnaryOperator<@Nullable Object> mapper) {
        ToolStream source = this;
        return new ToolStream() {
            @Override
            public boolean hasNext() {
                return source.hasNext();
            }

            @Override
            public @Nullable Object next() {
                return mapper.apply(source.next());
            }

            @Override
            public void close() {
                source.close();
            }
        };
    }
}
