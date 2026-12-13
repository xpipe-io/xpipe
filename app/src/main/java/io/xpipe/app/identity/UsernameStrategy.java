package io.xpipe.app.identity;

import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.util.FailableSupplier;

import lombok.EqualsAndHashCode;
import lombok.ToString;

import java.util.Objects;
import java.util.Optional;

public interface UsernameStrategy {

    boolean hasUser();

    Optional<String> getFixedUsername();

    String retrieveUsername() throws Exception;

    @EqualsAndHashCode
    @ToString
    final class None implements UsernameStrategy {

        @Override
        public boolean hasUser() {
            return false;
        }

        @Override
        public Optional<String> getFixedUsername() {
            return Optional.empty();
        }

        @Override
        public String retrieveUsername() {
            return null;
        }
    }

    @EqualsAndHashCode
    @ToString
    final class Fixed implements UsernameStrategy {

        private final String username;

        public Fixed(String username) {
            this.username = username;
        }

        public String get() {
            return username;
        }

        @Override
        public boolean hasUser() {
            return getFixedUsername().isPresent();
        }

        @Override
        public Optional<String> getFixedUsername() {
            return Optional.ofNullable(username);
        }

        @Override
        public String retrieveUsername() {
            if (username == null) {
                throw ErrorEventFactory.expected(new IllegalStateException("No username specified"));
            }
            return username;
        }
    }

    final class Dynamic implements UsernameStrategy {

        private final Object source;
        private final FailableSupplier<String> username;

        public Dynamic(Object source, FailableSupplier<String> username) {
            this.source = source;
            this.username = username;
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
        public boolean hasUser() {
            return true;
        }

        @Override
        public Optional<String> getFixedUsername() {
            return Optional.empty();
        }

        @Override
        public String retrieveUsername() throws Exception {
            return username.get();
        }
    }
}
