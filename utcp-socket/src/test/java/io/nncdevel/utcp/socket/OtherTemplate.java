package io.nncdevel.utcp.socket;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.auth.Auth;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** A call template of another protocol. */
record OtherTemplate() implements CallTemplate {

    @Override
    public String name() {
        return "other";
    }

    @Override
    public String callTemplateType() {
        return "other";
    }

    @Override
    public @Nullable Auth auth() {
        return null;
    }

    @Override
    public @Nullable List<String> allowedCommunicationProtocols() {
        return null;
    }
}
