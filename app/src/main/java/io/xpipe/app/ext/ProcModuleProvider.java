package io.xpipe.app.ext;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.base.ModalOverlay;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.CommandControl;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.process.ShellDialect;
import io.xpipe.app.secret.SecretRetrievalStrategy;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.DataStore;
import io.xpipe.app.store.RawShellSessionStore;
import io.xpipe.app.store.ShellStore;
import io.xpipe.app.store.StoreSession;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.HttpProxy;
import io.xpipe.app.util.RemoteDesktopDockContentEntry;
import io.xpipe.app.util.SecretValue;
import io.xpipe.app.vnc.VncBaseStore;

import javafx.beans.property.Property;

import io.modelcontextprotocol.server.McpServerFeatures;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.UUID;

public abstract class ProcModuleProvider {

    private static ProcModuleProvider INSTANCE;

    public static class Loader implements ModuleLayerLoader {

        @Override
        public void init(ModuleLayer layer) {
            INSTANCE = ServiceLoader.load(layer, ProcModuleProvider.class).stream()
                    .map(p -> p.get())
                    .findFirst()
                    .orElseThrow(() -> ExtensionException.corrupt("Missing proc provider"));
        }
    }

    public static ProcModuleProvider get() {
        return INSTANCE;
    }

    public abstract void postInitWebtopSetup();

    public abstract String generatePublicSshKey(SecretValue privateKey, SecretRetrievalStrategy passphrase);

    public abstract Optional<String> generatePublicSshKey(FilePath file) throws Exception;

    public abstract void showSshKeygenDialog(String commentDefault, Property<?> identityProperty);

    public abstract ShellStore subShellEnvironment(DataStoreEntryRef<ShellStore> s, ShellDialect dialect);

    public abstract RemoteDesktopDockContentEntry createVncSession(
            DataStoreEntryRef<VncBaseStore> ref, Runnable onKill);

    public abstract DataStoreEntryRef<ShellStore> elevated(DataStoreEntryRef<ShellStore> e);

    public abstract void reset();

    public abstract ShellControl withDefaultScripts(ShellControl pc);

    public abstract CommandControl command(ShellControl parent, CommandBuilder command, CommandBuilder terminalCommand);

    public abstract ShellControl createLocalProcessControl(boolean stoppable);

    public abstract Object getStorageSyncHandler();

    public abstract ShellDialect getEffectiveLocalDialect();

    public abstract boolean supportsReverseTunnel(DataStore store);

    public abstract StoreSession createReverseTunnel(DataStore store, int remotePort, int localPort);

    public ShellDialect getNextFallbackDialect() {
        var av = getAvailableLocalDialects();
        var index = av.indexOf(getEffectiveLocalDialect());
        var next = (index + 1) % av.size();
        return av.get(next);
    }

    public abstract void toggleFallbackShell();

    public abstract List<ShellDialect> getAvailableLocalDialects();

    public abstract <T extends DataStore> DataStoreEntryRef<T> replace(DataStoreEntryRef<T> ref);

    public abstract ModalOverlay createNetworkScanModal();

    public abstract void cloneRepositoryShallow(String url, Path target, String sparsePattern) throws Exception;

    public abstract void pullRepository(Path target) throws Exception;

    public abstract Optional<HttpProxy> getHttpProxy(DataStoreEntryRef<?> store);

    public abstract void addAskpassEnvironment(
            CommandBuilder b, String prefix, UUID requestId, UUID secretId, String... askpassName);

    public abstract void refreshWsl();

    public abstract void showWebtopDeploymentDialog();

    public abstract void openWebtopUrl(URI uri) throws Exception;

    public abstract void importRdpFile(Path file) throws Exception;

    public abstract BaseRegionBuilder<?, ?> createCustomSshAgentTest();

    public abstract void runElevatedCommand(CommandBuilder b) throws Exception;

    public abstract List<McpServerFeatures.SyncToolSpecification> createMcpCommandTools() throws IOException;

    public abstract String startMcpInteractiveSession(
            DataStoreEntryRef<?> ref, RawShellSessionStore.Instance given, UUID session) throws Exception;

    // Stops the commands of all sessions if no session is given
    public abstract void stopMcpAsyncCommands(UUID session);
}
