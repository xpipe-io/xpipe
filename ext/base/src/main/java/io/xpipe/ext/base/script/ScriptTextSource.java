package io.xpipe.ext.base.script;

import io.xpipe.app.comp.base.IntegratedTextAreaComp;
import io.xpipe.app.comp.base.TextFieldComp;
import io.xpipe.app.core.AppCache;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.hub.creation.StoreChoiceComp;
import io.xpipe.app.hub.list.StoreViewState;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.process.OsFileSystem;
import io.xpipe.app.process.ShellDialect;
import io.xpipe.app.process.ShellDialectChoiceComp;
import io.xpipe.app.process.ShellScript;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.DataStoreCreationCategory;
import io.xpipe.app.store.DataStoreDependencies;
import io.xpipe.app.util.DocumentationLink;
import io.xpipe.app.util.HttpHelper;
import io.xpipe.app.util.UuidHelper;
import io.xpipe.app.util.ValidationException;
import io.xpipe.app.util.Validators;

import javafx.beans.binding.Bindings;
import javafx.beans.property.Property;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.SneakyThrows;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
    @JsonSubTypes.Type(value = ScriptTextSource.InPlace.class),
    @JsonSubTypes.Type(value = ScriptTextSource.Url.class),
    @JsonSubTypes.Type(value = ScriptTextSource.SourceReference.class)
})
public interface ScriptTextSource {

    @JsonTypeName("inPlace")
    @Value
    @Jacksonized
    @Builder
    class InPlace implements ScriptTextSource {

        ShellDialect dialect;
        ShellScript text;

        @SuppressWarnings("unused")
        public static String getOptionsNameKey() {
            return "scriptSourceTypeInPlace";
        }

        @SuppressWarnings("unused")
        static OptionsBuilder createOptions(Property<InPlace> property) {
            var dialect = new SimpleObjectProperty<>(property.getValue().getDialect());
            var text = new SimpleObjectProperty<>(property.getValue().getText());

            var availableDialects = ScriptDialects.getSupported();
            var choice = new ShellDialectChoiceComp(
                    availableDialects, dialect, ShellDialectChoiceComp.NullHandling.NULL_IS_ALL);

            return new OptionsBuilder()
                    .name("minimumShellDialect")
                    .description("minimumShellDialectDescription")
                    .documentationLink(DocumentationLink.SCRIPTING_COMPATIBILITY)
                    .addComp(choice, dialect)
                    .name("scriptContents")
                    .description("scriptContentsDescription")
                    .documentationLink(DocumentationLink.SCRIPTING_EDITING)
                    .addComp(
                            IntegratedTextAreaComp.script(
                                    text,
                                    Bindings.createStringBinding(
                                            () -> {
                                                return dialect.getValue() != null
                                                        ? dialect.getValue().getScriptFileEnding()
                                                        : "sh";
                                            },
                                            dialect),
                                    true),
                            text)
                    .bind(
                            () -> InPlace.builder()
                                    .dialect(dialect.get())
                                    .text(text.get())
                                    .build(),
                            property);
        }

        @Override
        public List<DataStoreEntryRef<?>> getDependencies() {
            return List.of();
        }

        @Override
        public void checkComplete() {}

        @Override
        public void checkAvailable() {}

        @Override
        public void validate() {
            checkAvailable();
        }

        @Override
        public String toLocationSummary() {
            return null;
        }

        @Override
        public ShellScript getText() {
            return text != null ? text : ShellScript.empty();
        }
    }

    @JsonTypeName("url")
    @Value
    @Jacksonized
    @Builder
    class Url implements ScriptTextSource {

        ShellDialect dialect;
        String url;

        @SuppressWarnings("unused")
        public static String getOptionsNameKey() {
            return "scriptSourceTypeUrl";
        }

        @SuppressWarnings("unused")
        static OptionsBuilder createOptions(Property<Url> property) {
            var dialect = new SimpleObjectProperty<>(property.getValue().getDialect());
            var url = new SimpleStringProperty(property.getValue().getUrl());

            var availableDialects = ScriptDialects.getSupported();
            var choice = new ShellDialectChoiceComp(
                    availableDialects, dialect, ShellDialectChoiceComp.NullHandling.NULL_IS_ALL);

            return new OptionsBuilder()
                    .name("minimumShellDialect")
                    .description("minimumShellDialectDescription")
                    .documentationLink(DocumentationLink.SCRIPTING_COMPATIBILITY)
                    .addComp(choice, dialect)
                    .nameAndDescription("scriptTextSourceUrl")
                    .addComp(
                            new TextFieldComp(url)
                                    .apply(textField -> textField.setPromptText("https://example.com/my-script.sh")),
                            url)
                    .nonNull()
                    .bind(
                            () -> Url.builder()
                                    .dialect(dialect.get())
                                    .url(url.get())
                                    .build(),
                            property);
        }

        public void refresh() throws Exception {
            var path = getLocalPath();
            var req = HttpRequest.newBuilder().GET().uri(URI.create(url)).build();
            var r = HttpHelper.client().send(req, HttpResponse.BodyHandlers.ofString());
            HttpHelper.checkOrThrow(r);

            Files.createDirectories(path.getParent());
            Files.writeString(path, r.body());
        }

        private Path getLocalPath() {
            return AppCache.getBasePath().resolve("scripts").resolve(getName());
        }

        private String getName() {
            var id = UuidHelper.generateFromObject(url).toString();

            String name = null;
            try {
                // Only use the path, without any query string or fragment
                var path = URI.create(url).getPath();
                name = path != null ? path.substring(path.lastIndexOf('/') + 1) : null;
            } catch (IllegalArgumentException ignored) {}

            if (name == null) {
                return id;
            }

            name = OsFileSystem.ofLocal().makeFileSystemCompatible(name);
            if (name.isEmpty()) {
                return id;
            }

            // Keep the file extension at the end
            var dot = name.lastIndexOf('.');
            var base = dot > 0 ? name.substring(0, dot) : name;
            var extension = dot > 0 ? name.substring(dot) : "";
            // Prevent file names that are too long
            if (base.length() > 64) {
                base = base.substring(0, 64);
            }
            return base + "-" + id + extension;
        }

        @Override
        public void checkComplete() throws ValidationException {
            Validators.nonNull(url);
            if (!isValidUrl()) {
                throw new ValidationException(AppI18n.get("scriptTextSourceUrlInvalid", url));
            }
        }

        // The HTTP client throws for all other URLs
        private boolean isValidUrl() {
            try {
                var uri = URI.create(url);
                return ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                        && uri.getHost() != null;
            } catch (IllegalArgumentException e) {
                return false;
            }
        }

        @Override
        public void checkAvailable() {
            if (!Files.exists(getLocalPath())) {
                throw ErrorEventFactory.expected(
                        new IllegalStateException("Script URL " + url + " has not been initialized"));
            }
        }

        @Override
        public void validate() throws Exception {
            // Enabling also validates, so don't require network access when a cached copy exists
            if (!Files.exists(getLocalPath())) {
                refresh();
            }
            checkAvailable();
        }

        @Override
        public String toLocationSummary() {
            var cleaned = url.replace("http://", "")
                    .replace("https://", "")
                    .replace("file://", "")
                    .replace("ssh://", "")
                    .replace("raw.githubusercontent.com/", "")
                    .replace("github.com/", "")
                    .replace("refs/heads/", "");
            return AppI18n.get("sourcedFrom", cleaned);
        }

        @Override
        @SneakyThrows
        public ShellScript getText() {
            var path = getLocalPath();

            if (!Files.exists(path)) {
                return ShellScript.empty();
            }

            try {
                var r = Files.readString(path);
                return ShellScript.of(r);
            } catch (IOException e) {
                ErrorEventFactory.fromThrowable(e).expected().handle();
                return ShellScript.empty();
            }
        }

        @Override
        public List<DataStoreEntryRef<?>> getDependencies() {
            return List.of();
        }
    }

    @JsonTypeName("source")
    @Value
    @Jacksonized
    @Builder
    class SourceReference implements ScriptTextSource {

        DataStoreEntryRef<ScriptCollectionSourceStore> ref;
        String name;

        @SuppressWarnings("unused")
        public static String getOptionsNameKey() {
            return "scriptSourceTypeSource";
        }

        @SuppressWarnings("unused")
        static OptionsBuilder createOptions(Property<SourceReference> property) {
            var ref = new SimpleObjectProperty<>(property.getValue().getRef());
            var name = new SimpleStringProperty(property.getValue().getName());

            var sourceChoice = new StoreChoiceComp<>(
                    null,
                    ref,
                    ScriptCollectionSourceStore.class,
                    ignored -> true,
                    StoreViewState.get().getAllScriptsCategory(),
                    StoreViewState.get().getScriptSourcesCategory(),
                    true,
                    DataStoreCreationCategory.SCRIPT_SOURCE);

            return new OptionsBuilder()
                    .nameAndDescription("scriptCollectionSourceEntry")
                    .addComp(sourceChoice, ref)
                    .nonNull()
                    .nameAndDescription("scriptSourceName")
                    .addString(name)
                    .nonNull()
                    .bind(
                            () -> SourceReference.builder()
                                    .ref(ref.getValue())
                                    .name(name.getValue())
                                    .build(),
                            property);
        }

        @Override
        @SneakyThrows
        public void checkComplete() {
            Validators.nonNull(ref);
            Validators.nonNull(name);
            ref.checkComplete();
        }

        @Override
        public void checkAvailable() {
            var cached = ref.getStore().getState().getEntries();
            if (cached == null) {
                throw ErrorEventFactory.expected(
                        new IllegalStateException("Source " + ref.get().getName() + " has not been initialized"));
            }

            var found = cached.stream()
                    .filter(e -> e.getName().equals(name))
                    .findFirst()
                    .orElse(null);
            if (found == null) {
                throw ErrorEventFactory.expected(new IllegalStateException("Script file " + name
                        + " not found in local cache for source " + ref.get().getName()));
            }

            if (!Files.exists(found.getLocalFile())) {
                throw ErrorEventFactory.expected(new IllegalStateException(
                        "Referenced script file " + found.getLocalFile() + " does not exist"));
            }
        }

        @Override
        public void validate() {
            checkAvailable();
        }

        @Override
        public String toLocationSummary() {
            return AppI18n.get("sourcedFrom", ref.get().getName() + "/" + name);
        }

        @Override
        public ShellDialect getDialect() {
            var found = findSourceEntryIfPossible();
            return found != null ? found.getDialect() : null;
        }

        @Override
        @SneakyThrows
        public ShellScript getText() {
            var found = findSourceEntryIfPossible();
            if (found == null) {
                return ShellScript.empty();
            }

            if (!Files.exists(found.getLocalFile())) {
                return ShellScript.empty();
            }

            try {
                var r = Files.readString(found.getLocalFile());
                return ShellScript.of(r);
            } catch (IOException e) {
                ErrorEventFactory.fromThrowable(e).expected().handle();
                return ShellScript.empty();
            }
        }

        @Override
        public List<DataStoreEntryRef<?>> getDependencies() {
            return DataStoreDependencies.of(ref);
        }

        private ScriptCollectionSourceEntry findSourceEntryIfPossible() {
            if (ref == null) {
                return null;
            }

            var cached = ref.getStore().getState().getEntries();
            if (cached == null) {
                return null;
            }

            var found = cached.stream()
                    .filter(e -> e.getName().equals(name))
                    .findFirst()
                    .orElse(null);
            if (found == null) {
                return null;
            }

            return found;
        }
    }

    void checkComplete() throws ValidationException;

    void checkAvailable();

    void validate() throws Exception;

    String toLocationSummary();

    ShellDialect getDialect();

    ShellScript getText();

    List<DataStoreEntryRef<?>> getDependencies();

    static List<Class<?>> getClasses() {
        var l = new ArrayList<Class<?>>();
        l.add(InPlace.class);
        l.add(SourceReference.class);
        l.add(Url.class);
        return l;
    }
}
