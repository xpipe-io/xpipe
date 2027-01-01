package io.xpipe.app.identity;

import io.xpipe.app.util.FailableSupplier;

import lombok.EqualsAndHashCode;
import lombok.ToString;

import java.util.Objects;

public interface PublicKeyStrategy {

    String retrievePublicKey() throws Exception;

    @EqualsAndHashCode
    @ToString
    final class Fixed implements PublicKeyStrategy {

        public static Fixed of(String publicKey) {
            return publicKey != null && !publicKey.isBlank() ? new Fixed(publicKey) : null;
        }

        private final String publicKey;

        private Fixed(String publicKey) {
            this.publicKey = publicKey;
        }

        @Override
        public String retrievePublicKey() {
            return publicKey;
        }
    }

    final class Dynamic implements PublicKeyStrategy {

        private final Object source;
        private final FailableSupplier<String> publicKey;

        public Dynamic(Object source, FailableSupplier<String> publicKey) {
            this.source = source;
            this.publicKey = publicKey;
        }

        @Override
        public int hashCode() {
            return Objects.hashCode(source);
        }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof Dynamic d && Objects.equals(source, d.source);
        }

        @Override
        public String toString() {
            return "<dynamic>";
        }

        @Override
        public String retrievePublicKey() throws Exception {
            return publicKey.get();
        }
    }
}
