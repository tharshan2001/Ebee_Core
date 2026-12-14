package com.ebee.common.json;

import com.ebee.common.port.PrivateLinkPort;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.BeanProperty;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.ser.ContextualSerializer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;

import java.io.IOException;

/** Writes a signed link in place of a stored file address. See {@link PrivateFile}. */
public class PrivateFileSerializer extends JsonSerializer<String> implements ContextualSerializer {

    private final PrivateLinkPort signer;
    private final String folder;

    /** For mappers built outside Spring: the address is written as stored, which does not open the file. */
    public PrivateFileSerializer() {
        this(null, null);
    }

    @Autowired
    public PrivateFileSerializer(ObjectProvider<PrivateLinkPort> signer) {
        this(signer.getIfAvailable(), null);
    }

    private PrivateFileSerializer(PrivateLinkPort signer, String folder) {
        this.signer = signer;
        this.folder = folder;
    }

    @Override
    public JsonSerializer<?> createContextual(SerializerProvider serializers, BeanProperty property) {
        PrivateFile field = property == null ? null : property.getAnnotation(PrivateFile.class);
        return field == null ? this : new PrivateFileSerializer(signer, field.value());
    }

    @Override
    public void serialize(String value, JsonGenerator gen, SerializerProvider serializers) throws IOException {
        gen.writeString(signer == null || folder == null ? value : signer.linkFor(value, folder));
    }
}
