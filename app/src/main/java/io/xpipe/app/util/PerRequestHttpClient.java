package io.xpipe.app.util;

import io.xpipe.app.issue.ErrorEventFactory;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import java.io.IOException;
import java.net.Authenticator;
import java.net.ConnectException;
import java.net.CookieHandler;
import java.net.ProxySelector;
import java.net.http.*;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Function;

public final class PerRequestHttpClient extends HttpClient {

    private final HttpClient.Builder builder;
    private final HttpProxy proxy;
    private volatile boolean closed;
    private HttpClient configClient;

    public PerRequestHttpClient(HttpClient.Builder builder, HttpProxy proxy) {
        this.builder = builder;
        this.proxy = proxy;
    }

    private <T> T withClient(Function<HttpClient, T> function) throws IOException {
        if (closed) {
            throw new IOException("closed");
        }

        var client = builder.build();
        try {
            return function.apply(client);
        } finally {
            client.shutdown();
        }
    }

    private synchronized HttpClient getConfigClient() {
        if (configClient == null) {
            configClient = builder.build();
            configClient.shutdown();
        }
        return configClient;
    }

    private void reportTarget(HttpRequest request, IOException e) {
        var uri = request.uri();
        var host = uri.getHost() != null ? uri.getHost() : uri.getScheme();
        var description = proxy != null ?
                "Unable to connect to " + host + " via proxy " + proxy.getHost() + ":" + proxy.getPort() :
                "Unable to connect to " + host;
        ErrorEventFactory.preconfigure(ErrorEventFactory.fromThrowable(e).description(description));
    }

    @Override
    public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> responseBodyHandler) throws IOException, InterruptedException {
        if (closed) {
            throw new IOException("closed");
        }

        var client = builder.build();
        try {
            return client.send(request, responseBodyHandler);
        } catch (ConnectException | HttpConnectTimeoutException e) {
            reportTarget(request, e);
            throw e;
        } finally {
            client.shutdown();
        }
    }

    @Override
    public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request, HttpResponse.BodyHandler<T> responseBodyHandler) {
        try {
            return withClient(client -> client.sendAsync(request, responseBodyHandler));
        } catch (IOException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    @Override
    public <T> CompletableFuture<HttpResponse<T>> sendAsync(
            HttpRequest request, HttpResponse.BodyHandler<T> responseBodyHandler,
            HttpResponse.PushPromiseHandler<T> pushPromiseHandler
    ) {
        try {
            return withClient(client -> client.sendAsync(request, responseBodyHandler, pushPromiseHandler));
        } catch (IOException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    @Override
    public Optional<CookieHandler> cookieHandler() {
        return getConfigClient().cookieHandler();
    }

    @Override
    public Optional<Duration> connectTimeout() {
        return getConfigClient().connectTimeout();
    }

    @Override
    public Redirect followRedirects() {
        return getConfigClient().followRedirects();
    }

    @Override
    public Optional<ProxySelector> proxy() {
        return getConfigClient().proxy();
    }

    @Override
    public SSLContext sslContext() {
        return getConfigClient().sslContext();
    }

    @Override
    public SSLParameters sslParameters() {
        return getConfigClient().sslParameters();
    }

    @Override
    public Optional<Authenticator> authenticator() {
        return getConfigClient().authenticator();
    }

    @Override
    public Version version() {
        return getConfigClient().version();
    }

    @Override
    public Optional<Executor> executor() {
        return getConfigClient().executor();
    }

    @Override
    public void shutdown() {
        closed = true;
    }

    @Override
    public boolean awaitTermination(Duration duration) {
        return closed;
    }

    @Override
    public boolean isTerminated() {
        return closed;
    }

    @Override
    public void shutdownNow() {
        closed = true;
    }

    @Override
    public void close() {
        closed = true;
    }
}
