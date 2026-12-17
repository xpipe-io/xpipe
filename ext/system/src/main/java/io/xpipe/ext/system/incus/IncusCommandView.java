package io.xpipe.ext.system.incus;

import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.process.*;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.NetworkContainerStoreState;
import io.xpipe.app.util.JacksonMapper;
import io.xpipe.ext.base.identity.IdentityValue;

import lombok.NonNull;
import lombok.Value;
import tools.jackson.databind.JsonNode;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.Supplier;

public class IncusCommandView extends CommandViewBase {

    public IncusCommandView(ShellControl shellControl) {
        super(shellControl);
    }

    public Project project(String project) {
        return new Project(project);
    }

    public class Project extends CommandView {

        private final String project;

        public Project(String project) {
            this.project = project;
        }

        @Override
        protected CommandControl build(Consumer<CommandBuilder> builder) {
            var cmd = CommandBuilder.of().add("incus").add("--project", project != null ? project : "default");
            builder.accept(cmd);
            return shellControl
                    .command(cmd)
                    .withErrorFormatter(IncusCommandView::formatErrorMessage)
                    .withExceptionConverter(IncusCommandView::convertException)
                    .elevated(requiresElevation());
        }

        @Override
        protected ShellControl getShellControl() {
            return IncusCommandView.this.getShellControl();
        }

        @Override
        public Project start() throws Exception {
            shellControl.start();
            return this;
        }

        public void start(String containerName) throws Exception {
            build(commandBuilder -> commandBuilder.add("start").addQuoted(containerName))
                    .execute();
        }

        public void stop(String containerName) throws Exception {
            build(commandBuilder -> commandBuilder.add("stop").addQuoted(containerName))
                    .execute();
        }

        public void forceStop(String containerName) throws Exception {
            build(commandBuilder -> commandBuilder.add("stop").addQuoted(containerName).add("--force"))
                    .execute();
        }

        public void pause(String containerName) throws Exception {
            build(commandBuilder -> commandBuilder.add("pause").addQuoted(containerName))
                    .execute();
        }

        public CommandControl console(String containerName) {
            return build(commandBuilder -> commandBuilder.add("console").addQuoted(containerName));
        }

        public CommandControl configEdit(String containerName) {
            return build(commandBuilder -> commandBuilder.add("config", "edit").addQuoted(containerName));
        }

        public Optional<ContainerEntry> queryContainerState(String containerName) throws Exception {
            // The name filter also matches other instances that start with the same name
            var l = listContainers(
                    build(commandBuilder -> commandBuilder.add("list", "-f", "json").addQuoted(containerName)));
            return l.stream()
                    .filter(containerEntry -> containerEntry.getName().equals(containerName))
                    .findFirst();
        }

        public ShellControl exec(String container, String user, Supplier<Boolean> busybox) {
            var sub = shellControl.subShell();
            sub.setDumbOpen(createOpenFunction(container, user, false, busybox));
            sub.setTerminalOpen(createOpenFunction(container, user, true, busybox));
            return sub.withExceptionConverter(IncusCommandView::convertException)
                    .elevated(requiresElevation());
        }

        private ShellOpenFunction createOpenFunction(
                String containerName, String user, boolean terminal, Supplier<Boolean> busybox) {
            return new ShellOpenFunction() {
                @Override
                public CommandBuilder prepareWithoutInitCommand() {
                    var b = execCommand(containerName, terminal).add("su", "-l");
                    if (user != null) {
                        b.addQuoted(user);
                    }
                    return b;
                }

                @Override
                public CommandBuilder prepareWithInitCommand(@NonNull String command) {
                    var b = execCommand(containerName, terminal).add("su", "-l");
                    if (user != null) {
                        b.addQuoted(user);
                    }
                    return b.add(sc -> {
                                var suType = busybox.get();
                                if (suType) {
                                    return "-c";
                                } else {
                                    return "--session-command";
                                }
                            })
                            .addLiteral(command);
                }
            };
        }

        private CommandBuilder execCommand(String containerName, boolean terminal) {
            var c = CommandBuilder.of()
                    .add("incus")
                    .add("--project", project != null ? project : "default")
                    .add("exec", terminal ? "-t" : "-T");
            return c.addQuoted(containerName).add("--");
        }
    }

    private static ElevationFunction requiresElevation() {
        return ElevationFunction.cached("incusRequiresElevation", new ElevationFunction() {
            @Override
            public String getPrefix() {
                return "Incus";
            }

            @Override
            public boolean isSpecified() {
                return true;
            }

            @Override
            public boolean apply(ShellControl shellControl) throws Exception {
                // This is not perfect as it does not respect custom locations for the Incus socket
                // Sadly the socket location changes based on the installation type, and we can't dynamically query the
                // path
                return !shellControl
                        .command("{ test -S /var/lib/incus/unix.socket && test -w /var/lib/incus/unix.socket; } || "
                                + "{ test -S /var/snap/incus/common/incus/unix.socket && test -w /var/snap/incus/common/incus/unix.socket; } || "
                                + "{ test -S /var/snap/incus/common/incus/unix.socket.user && test -w /var/snap/incus/common/incus/unix.socket.user; } || "
                                + "{ test -S /var/lib/incus/unix.socket.user && test -w /var/lib/incus/unix.socket.user; }")
                        .executeAndCheck();
            }
        });
    }

    private static String formatErrorMessage(String s) {
        return s;
    }

    private static <T extends Throwable> T convertException(T s) {
        return ErrorEventFactory.expectedIfContains(s);
    }

    @Override
    protected CommandControl build(Consumer<CommandBuilder> builder) {
        var cmd = CommandBuilder.of().add("incus");
        builder.accept(cmd);
        return shellControl
                .command(cmd)
                .withErrorFormatter(IncusCommandView::formatErrorMessage)
                .withExceptionConverter(IncusCommandView::convertException)
                .elevated(requiresElevation());
    }

    @Override
    public IncusCommandView start() throws Exception {
        shellControl.start();
        return this;
    }

    public boolean isSupported() throws Exception {
        return shellControl
                .command("incus --help")
                .withErrorFormatter(IncusCommandView::formatErrorMessage)
                .withExceptionConverter(IncusCommandView::convertException)
                .executeAndCheck();
    }

    public String version() throws Exception {
        return build(commandBuilder -> commandBuilder.add("version")).readStdoutOrThrow();
    }

    public List<DataStoreEntryRef<IncusContainerStore>> listContainers(DataStoreEntryRef<IncusInstallStore> store)
            throws Exception {
        return listContainers(build(commandBuilder -> commandBuilder.add("list", "--all-projects", "-f", "json")))
                .stream()
                .map(s -> {
                    boolean running = "Running".equals(s.getState());
                    var c = new IncusContainerStore(
                            store, s.getProject(), s.getName(), IdentityValue.ofBreakout(store.get()));
                    var entry = DataStoreEntry.createNew(c.getContainerName(), c);
                    entry.setStorePersistentState(NetworkContainerStoreState.builder()
                            .containerState(s.getState())
                            .running(running)
                            .ipv4(s.getIpv4Address())
                            .ipv6(s.getIpv6Address())
                            .build());
                    return entry.<IncusContainerStore>ref();
                })
                .toList();
    }

    @Value
    public static class ContainerEntry {
        String project;
        String name;
        boolean virtualMachine;
        String state;
        String ipv4Address;
        String ipv6Address;
    }

    private List<ContainerEntry> listContainers(CommandControl command) throws Exception {
        try (var c = command.start()) {
            var output = c.readStdoutOrThrow();
            var json = JacksonMapper.getDefault().readTree(output);
            var l = new ArrayList<ContainerEntry>();
            for (JsonNode jsonNode : json) {
                var status = jsonNode.required("status").stringValue();
                var project = jsonNode.required("project").stringValue();
                var name = jsonNode.required("name").stringValue();
                var type = jsonNode.path("type");
                var virtualMachine = type.isString() && type.stringValue().equals("virtual-machine");
                var state = jsonNode.required("state");
                var network = state.get("network");
                String ipv4 = null;
                String ipv6 = null;
                if (network != null) {
                    // Interfaces that are created inside the instance, e.g. docker bridges, have no host side
                    var interfaces = network.propertyNames().stream()
                            .filter(n -> !n.equals("lo"))
                            .sorted(Comparator.comparing((String n) -> !n.equals("eth0"))
                                    .thenComparing(n -> {
                                        var hostName = network.required(n).path("host_name");
                                        return !hostName.isString()
                                                || hostName.stringValue().isEmpty();
                                    }))
                            .toList();
                    for (String field : interfaces) {
                        for (JsonNode address : network.required(field).path("addresses")) {
                            if (!address.required("scope").stringValue().equals("global")) {
                                continue;
                            }

                            var family = address.required("family").stringValue();
                            if (family.equals("inet") && ipv4 == null) {
                                ipv4 = address.required("address").stringValue();
                            } else if (family.equals("inet6") && ipv6 == null) {
                                ipv6 = address.required("address").stringValue();
                            }
                        }

                        if (ipv4 != null || ipv6 != null) {
                            break;
                        }
                    }
                }
                l.add(new ContainerEntry(project, name, virtualMachine, status, ipv4, ipv6));
            }
            return l;
        } catch (ProcessOutputException ex) {
            if (ex.getOutput().contains("Error: unknown flag: --all-projects")) {
                return List.of();
            } else {
                throw ex;
            }
        }
    }
}
