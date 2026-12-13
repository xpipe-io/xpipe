package io.xpipe.app.store;

public interface SingletonSessionStore<T extends StoreSession>
        extends ExpandedLifecycleStore, InternalCacheDataStore, SessionListener {

    @Override
    default void finalizeStore() throws Exception {
        stopSessionIfNeeded();
    }

    default boolean isSessionRunning() {
        return getCache("sessionRunning", Boolean.class, false);
    }

    default boolean isSessionEnabled() {
        return getCache("sessionEnabled", Boolean.class, false);
    }

    default void setSessionEnabled(boolean value) {
        setCache("sessionEnabled", value);
    }

    @Override
    default void onStateChange(boolean running) {
        setSessionEnabled(running);
        setCache("sessionRunning", running);
    }

    T newSession();

    Class<?> getSessionClass();

    @SuppressWarnings("unchecked")
    default T getSession() {
        return (T) getCache("session", getSessionClass(), null);
    }

    default T startSessionIfNeeded() throws Exception {
        synchronized (this) {
            var s = getSession();
            if (s != null) {
                if (s.checkAliveQuiet()) {
                    return s;
                }

                try {
                    s.start();
                } catch (Exception ex) {
                    onStateChange(false);
                    throw ex;
                }
                onStateChange(true);
                return s;
            }

            try {
                s = newSession();
                if (s != null) {
                    setSessionEnabled(true);
                    // Register before starting so state changes during startup are not missed
                    s.addListener(this);
                    s.start();
                    setCache("session", s);
                    onStateChange(true);
                    return s;
                } else {
                    setSessionEnabled(false);
                    return null;
                }
            } catch (Exception ex) {
                setSessionEnabled(false);
                onStateChange(false);
                throw ex;
            }
        }
    }

    default void stopSessionIfNeeded() throws Exception {
        synchronized (this) {
            var ex = getSession();
            setSessionEnabled(false);
            if (ex != null) {
                try {
                    ex.stop();
                } finally {
                    onStateChange(false);
                    setCache("session", null);
                }
            }
        }
    }

    default void clearSession() {
        synchronized (this) {
            setSessionEnabled(false);
            onStateChange(false);
            setCache("session", null);
        }
    }
}
