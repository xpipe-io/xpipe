package io.xpipe.app.secret;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Value;

@JsonTypeName("none")
@Value
public class SecretNoneStrategy implements SecretRetrievalStrategy {

    @Override
    public SecretQuery query(SecretQueryType type) {
        return null;
    }

    @Override
    public boolean expectsQuery(SecretQueryType type) {
        return false;
    }
}
