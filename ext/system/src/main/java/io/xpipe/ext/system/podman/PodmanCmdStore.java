package io.xpipe.ext.system.podman;

import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.process.ExecutableLookup;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.*;
import io.xpipe.app.util.Validators;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.EqualsAndHashCode;
import lombok.Value;
import lombok.experimental.SuperBuilder;
import lombok.extern.jackson.Jacksonized;

import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@JsonTypeName("podmanCmd")
@SuperBuilder
@Jacksonized
@Value
public class PodmanCmdStore
        implements FixedHierarchyStore, StatefulDataStore<PodmanCmdStore.State>, SelfReferentialStore {

    DataStoreEntryRef<ShellStore> host;

    public PodmanCmdStore(DataStoreEntryRef<ShellStore> host) {
        this.host = host;
    }

    @Override
    public void enableShowAll() {
        setState(getState().toBuilder().showNonRunning(true).build());
    }

    @Override
    public boolean removeLeftovers() {
        return false;
    }

    @Override
    public List<DataStoreEntryRef<?>> getDependencies() {
        return DataStoreDependencies.of(host);
    }

    @Override
    public void checkComplete() throws Throwable {
        Validators.nonNull(host);
        Validators.isType(host, ShellStore.class);
        host.checkComplete();
    }

    private List<DataStoreEntryRef<PodmanContainerStore>> listContainers(ShellControl sc) throws Exception {
        var view = new PodmanCommandView(sc);
        var l = view.container().listContainersAndStates();
        var inspections = view.container()
                .inspectStates(l.stream()
                        .map(PodmanCommandView.Container.ContainerEntry::getName)
                        .toList());
        return l.stream()
                .map(s -> {
                    boolean running = s.getStatus().startsWith("Up");
                    var c = PodmanContainerStore.builder()
                            .cmd(getSelfEntry().ref())
                            .containerName(s.getName())
                            .build();
                    var entry = DataStoreEntry.createNew(s.getName(), c);
                    var inspection = inspections.get(s.getName());
                    entry.setStorePersistentState(PodmanContainerStoreState.builder()
                            .containerState(s.getStatus())
                            .imageName(s.getImage())
                            .running(running)
                            .systemdUnit(s.getSystemdUnit())
                            .startedAt(inspection != null ? inspection.getStartedAt() : null)
                            .finishedAt(inspection != null ? inspection.getFinishedAt() : null)
                            .health(inspection != null ? inspection.getHealth() : null)
                            .build());
                    return entry.<PodmanContainerStore>ref();
                })
                .toList();
    }

    private void updateState(String out) {
        // With a remote connection, the output contains a client and a server section with their own versions
        var nameMatcher = Pattern.compile("(?m)^Server:\\s+(.+)$").matcher(out);
        var hasServer = nameMatcher.find();
        var name = hasServer ? nameMatcher.group(1).strip() : null;

        var versionMatcher = Pattern.compile("(?m)^Version:\\s+(.+)$").matcher(out);
        var version = versionMatcher.find(hasServer ? nameMatcher.end() : 0)
                ? versionMatcher.group(1).strip()
                : null;

        setState(getState().toBuilder()
                .running(true)
                .serverName(name)
                .version(version)
                .build());
    }

    @Override
    public List<? extends DataStoreEntryRef<? extends FixedChildStore>> listChildren() throws Exception {
        var sc = getHost().getStore().getOrStartSession();
        var view = new PodmanCommandView(sc);
        ExecutableLookup.isSupported(() -> view.isSupported(), sc, "podman", "Podman CLI", host.get());
        var version = view.version();
        if (version.isEmpty()) {
            setState(getState().toBuilder().running(false).build());
            throw ErrorEventFactory.expected(new IllegalStateException("Podman daemon is not running"));
        }

        updateState(version.get());
        var containers = listContainers(sc);
        markRemovedContainers(containers);
        return containers;
    }

    // Leftovers are kept, so their state has to be updated here as the refresh only touches listed containers
    private void markRemovedContainers(List<DataStoreEntryRef<PodmanContainerStore>> containers) {
        var names = containers.stream()
                .map(ref -> ref.getStore().getContainerName())
                .collect(Collectors.toSet());
        for (var child : DataStorage.get().getStoreChildren(getSelfEntry())) {
            if (!(child.getStore() instanceof PodmanContainerStore c) || names.contains(c.getContainerName())) {
                continue;
            }

            var state = c.getState();
            if (!Boolean.FALSE.equals(state.getRunning()) || !"Removed".equals(state.getContainerState())) {
                c.setState(state.toBuilder()
                        .containerState("Removed")
                        .running(false)
                        .build());
            }
        }
    }

    @Value
    @EqualsAndHashCode(callSuper = true)
    @SuperBuilder(toBuilder = true)
    @Jacksonized
    public static class State extends DataStoreState {
        String serverName;
        String version;
        Boolean running;
        boolean showNonRunning;
    }
}
