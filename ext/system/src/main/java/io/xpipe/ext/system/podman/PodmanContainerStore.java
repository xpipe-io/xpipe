package io.xpipe.ext.system.podman;

import io.xpipe.app.process.ShellControl;
import io.xpipe.app.process.ShellControlFunction;
import io.xpipe.app.process.ShellControlParentStoreFunction;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.*;
import io.xpipe.app.util.LicenseRequiredException;
import io.xpipe.app.util.Validators;
import io.xpipe.ext.base.service.AbstractServiceStore;
import io.xpipe.ext.base.service.FixedServiceCreatorStore;
import io.xpipe.ext.base.service.MappedServiceStore;
import io.xpipe.ext.base.store.KillableStore;
import io.xpipe.ext.base.store.RestartableStore;
import io.xpipe.ext.base.store.StartableStore;
import io.xpipe.ext.base.store.StoppableStore;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Value;
import lombok.experimental.SuperBuilder;
import lombok.extern.jackson.Jacksonized;

import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.regex.Pattern;

@JsonTypeName("podman")
@SuperBuilder
@Jacksonized
@Value
public class PodmanContainerStore
        implements StartableStore,
                StoppableStore,
                RestartableStore,
                ShellStore,
                InternalCacheDataStore,
                FixedChildStore, KillableStore,
                StatefulDataStore<PodmanContainerStoreState>,
                FixedServiceCreatorStore,
                SelfReferentialStore,
                ContainerImageStore,
                NameableStore {

    DataStoreEntryRef<PodmanCmdStore> cmd;
    String containerName;

    @Override
    public List<DataStoreEntryRef<?>> getDependencies() {
        return DataStoreDependencies.of(cmd);
    }

    @Override
    public String getName() {
        return containerName;
    }

    @Override
    public String getImageName() {
        return getState().getImageName();
    }

    public PodmanCommandView.Container commandView(ShellControl parent) {
        return new PodmanCommandView(parent).container();
    }

    @Override
    public void start() throws Exception {
        var sc = getCmd().getStore().getHost().getStore().getOrStartSession();
        var view = commandView(sc);
        view.start(containerName, getState().getSystemdUnit());
        refreshAfterAction(sc);
    }

    @Override
    public void stop() throws Exception {
        stopSessionIfNeeded();
        var sc = getCmd().getStore().getHost().getStore().getOrStartSession();
        var view = commandView(sc);
        view.stop(containerName, getState().getSystemdUnit());
        refreshAfterAction(sc);
    }

    @Override
    public void kill() throws Exception {
        stopSessionIfNeeded();
        var sc = getCmd().getStore().getHost().getStore().getOrStartSession();
        var view = commandView(sc);
        view.kill(containerName);
        refreshAfterAction(sc);
    }

    @Override
    public List<? extends DataStoreEntryRef<? extends AbstractServiceStore>> createFixedServices() throws Exception {
        return findServices().stream()
                .map(s -> DataStoreEntry.createNew("Service", s).<MappedServiceStore>ref())
                .toList();
    }

    private List<MappedServiceStore> findServices() throws Exception {
        var entry = getSelfEntry();
        var view = commandView(getCmd().getStore().getHost().getStore().getOrStartSession());
        var out = view.port(containerName);
        // IPv6 host addresses contain colons themselves, so the port is after the last one
        var pattern = Pattern.compile("(\\d+)/\\w+\\s*->\\s*.+:(\\d+)");
        return out.lines()
                .map(l -> {
                    var matcher = pattern.matcher(l);
                    if (!matcher.matches()) {
                        return (MappedServiceStore) null;
                    }

                    var containerPort = Integer.parseInt(matcher.group(1));
                    var remotePort = Integer.parseInt(matcher.group(2));
                    return MappedServiceStore.builder()
                            .host(getCmd().getStore().getHost().asNeeded())
                            .displayParent(entry.ref())
                            .containerPort(containerPort)
                            .remotePort(remotePort)
                            .build();
                })
                .filter(dockerServiceStore -> dockerServiceStore != null)
                // The same port can be published on both an IPv4 and an IPv6 address
                .distinct()
                .toList();
    }

    @Override
    public Class<PodmanContainerStoreState> getStateClass() {
        return PodmanContainerStoreState.class;
    }

    @Override
    public OptionalInt getFixedId() {
        return OptionalInt.of(Objects.hash(containerName));
    }

    @Override
    public void checkComplete() throws Throwable {
        Validators.nonNull(cmd);
        Validators.isType(cmd, PodmanCmdStore.class);
        cmd.checkComplete();
        Validators.nonNull(containerName);
    }

    @Override
    public ShellControlFunction shellFunction() {
        return new ShellControlParentStoreFunction() {

            @Override
            public ShellControl control(ShellControl parent) throws Exception {
                refreshContainerState(getCmd().getStore().getHost().getStore().getOrStartSession());
                var pc = new PodmanCommandView(parent)
                        .container()
                        .exec(containerName, getState().getEffectiveDialect());
                pc.withSourceStore(PodmanContainerStore.this);
                pc.withShellStateInit(PodmanContainerStore.this);
                pc.onInit(sc -> {
                    setState(getState().toBuilder().shellMissing(false).build());
                    if (getState().getAvailableShellDialect() == null) {
                        setState(getState().toBuilder()
                                .availableShellDialect(ContainerStoreState.findSuitableDialect(sc))
                                .build());
                    }
                    sc.setOriginalShellDialect(getState().getEffectiveDialect());
                });
                pc.onStartupFail(throwable -> {
                    if (throwable instanceof LicenseRequiredException) {
                        return;
                    }

                    var hasShell = throwable.getMessage() == null
                            || !throwable.getMessage().contains("OCI runtime exec failed");
                    if (!hasShell) {
                        var stateBuilder = getState().toBuilder();
                        stateBuilder.shellMissing(true);
                        setState(stateBuilder.build());
                    }
                });
                return pc;
            }

            @Override
            public ShellStore getParentStore() {
                return getCmd().getStore().getHost().getStore();
            }
        };
    }

    private void refreshContainerState(ShellControl sc) throws Exception {
        var state = getState();
        var view = new PodmanCommandView(sc).container();
        var displayState = view.queryState(containerName);
        if (displayState.isEmpty()) {
            return;
        }

        var running = displayState.startsWith("Up");
        var inspection = view.inspectStates(List.of(containerName)).get(containerName);
        var builder = state.toBuilder().containerState(displayState).running(running);
        if (inspection != null) {
            builder.startedAt(inspection.getStartedAt())
                    .finishedAt(inspection.getFinishedAt())
                    .health(inspection.getHealth());
        }
        setState(builder.build());
    }

    @Override
    public void restart() throws Exception {
        stopSessionIfNeeded();
        var sc = getCmd().getStore().getHost().getStore().getOrStartSession();
        var view = commandView(sc);
        view.restart(containerName, getState().getSystemdUnit());
        refreshAfterAction(sc);
    }

    // A unit can remove its containers on stop and can manage multiple ones, e.g. for pods,
    // so only a refresh of the whole list picks up all changes
    private void refreshAfterAction(ShellControl sc) throws Exception {
        if (getState().getSystemdUnit() != null) {
            DataStorage.get().refreshChildrenOrThrow(cmd.get());
        } else {
            refreshContainerState(sc);
        }
    }
}
