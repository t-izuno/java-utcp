package io.nncdevel.utcp.socket;

import io.nncdevel.utcp.registry.MapReader;
import io.nncdevel.utcp.registry.Serializer;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.util.Map;
import java.util.Set;

/**
 * Converts {@link UdpCallTemplate} to and from its JSON object: {@code host}, {@code port},
 * {@code number_of_response_datagrams}, {@code request_data_format}, {@code request_data_template},
 * {@code response_byte_format}, and {@code timeout} (milliseconds).
 */
public final class UdpCallTemplateSerializer implements Serializer<UdpCallTemplate> {

    /** Creates the serializer. */
    public UdpCallTemplateSerializer() {
        // Stateless.
    }

    @Override
    public UdpCallTemplate fromMap(MapReader map) {
        SocketTemplateFields.requireNoAuth(map, UdpCallTemplate.TYPE);
        int datagrams = map.optInt("number_of_response_datagrams",
                UdpCallTemplate.DEFAULT_NUMBER_OF_RESPONSE_DATAGRAMS);
        if (datagrams < 0) {
            throw map.error("number_of_response_datagrams", "must not be negative");
        }
        RequestDataFormat format = SocketTemplateFields.requestDataFormat(map);
        return new UdpCallTemplate(map.callTemplateName(), SocketTemplateFields.host(map),
                SocketTemplateFields.port(map), datagrams, format, SocketTemplateFields.requestDataTemplate(map,
                        format),
                SocketTemplateFields.responseByteFormat(map),
                SocketTemplateFields.positiveInt(map, "timeout", UdpCallTemplate.DEFAULT_TIMEOUT_MILLIS),
                map.allowedCommunicationProtocols());
    }

    @Override
    public Map<String, Object> toMap(UdpCallTemplate value, UtcpRegistry registry) {
        Map<String, Object> map = registry.callTemplateBaseMap(value);
        map.put("host", value.host());
        map.put("port", value.port());
        map.put("number_of_response_datagrams", value.numberOfResponseDatagrams());
        SocketTemplateFields.putRequestAndResponse(map, value.requestDataFormat(), value.requestDataTemplate(),
                value.responseByteFormat());
        map.put("timeout", value.timeout());
        return map;
    }

    @Override
    public Set<String> explicitNullFields() {
        return Set.of(SocketTemplateFields.RESPONSE_BYTE_FORMAT);
    }
}
