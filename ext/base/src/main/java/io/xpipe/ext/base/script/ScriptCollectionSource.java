package io.xpipe.ext.base.script;

import io.xpipe.app.comp.base.ContextualFileReferenceChoiceComp;
import io.xpipe.app.core.AppCache;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.ext.ProcModuleProvider;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.process.OsFileSystem;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.util.ContextualFileReference;
import io.xpipe.app.util.UuidHelper;
import io.xpipe.app.util.ValidationException;
import io.xpipe.app.util.Validators;

import javafx.beans.property.*;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;

import java.io.IOException;
import java.net.URI;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
    @JsonSubTypes.Type(value = ScriptCollectionSource.Directory.class),
    @JsonSubTypes.Type(value = ScriptCollectionSource.GitRepository.class)
})
public interface ScriptCollectionSource {

    @JsonTypeName("directory")
    @Value
    @Jacksonized
    @Builder
    class Directory implements ScriptCollectionSource {

        ContextualFileReference path;

        @SuppressWarnings("unused")
        static OptionsBuilder createOptions(Property<Directory> property) {
            var path = new SimpleObjectProperty<>(
                    property.getValue().getPath() != null
                            ? property.getValue().getPath().toLocalAbsoluteFilePath()
                            : null);
            return new OptionsBuilder()
                    .nameAndDescription("scriptDirectory")
                    .addComp(
                            new ContextualFileReferenceChoiceComp(
                                    new ReadOnlyObjectWrapper<>(
                                            DataStorage.get().local().ref()),
                                    path,
                                    null,
                                    List.of(),
                                    entry -> DataStorage.get().local().equals(entry),
                                    true),
                            path)
                    .nonNull()
                    .bind(
                            () -> Directory.builder()
                                    .path(path.get() != null ? ContextualFileReference.of(path.get()) : null)
                                    .build(),
                            property);
        }

        @Override
        public void checkComplete() throws ValidationException {
            Validators.nonNull(path);
            // Check if path is invalid
            try {
                path.toLocalAbsoluteFilePath().asLocalPath();
            } catch (InvalidPathException e) {
                throw new ValidationException(e.getMessage());
            }
        }

        @Override
        public void prepare() {
            if (!Files.isDirectory(getLocalPath())) {
                throw ErrorEventFactory.expected(
                        new IllegalStateException("Source directory " + path + " does not exist"));
            }
        }

        @Override
        public Path getLocalPath() {
            return path.toLocalAbsoluteFilePath().asLocalPath();
        }

        @Override
        public String toSummary() {
            return path.toLocalAbsoluteFilePath().toString();
        }

        @Override
        public String toName() {
            return AppI18n.get("directorySource");
        }
    }

    @JsonTypeName("gitRepository")
    @Value
    @Jacksonized
    @Builder
    class GitRepository implements ScriptCollectionSource {

        String url;

        @SuppressWarnings("unused")
        static OptionsBuilder createOptions(Property<GitRepository> property) {
            var url = new SimpleStringProperty(property.getValue().getUrl());
            return new OptionsBuilder()
                    .nameAndDescription("scriptSourceUrl")
                    .addString(url)
                    .nonNull()
                    .bind(() -> GitRepository.builder().url(url.get()).build(), property);
        }

        private String getName() {
            var id = UuidHelper.generateFromObject(url).toString();

            // We want to support any kind of git URLs here, not only HTTPS

            String path;
            try {
                path = URI.create(url).getPath();
            } catch (IllegalArgumentException e) {
                path = null;
            }
            if (path == null) {
                path = url;
            }

            var segments = path.split("[/\\\\:]");
            var lastSegment = segments.length > 0 ? segments[segments.length - 1] : "";
            var name = OsFileSystem.ofLocal().makeFileSystemCompatible(lastSegment);
            if (name.isEmpty()) {
                return id;
            }

            if (name.length() > 64) {
                name = name.substring(0, 64);
            }
            return name + "-" + id.substring(0, 8);
        }

        @Override
        public void checkComplete() throws ValidationException {
            Validators.nonNull(url);
        }

        @Override
        public void prepare() throws Exception {
            if (Files.exists(getLocalPath())) {
                ProcModuleProvider.get().pullRepository(getLocalPath());
            } else {
                ProcModuleProvider.get().cloneRepositoryShallow(url, getLocalPath(), null);
            }
        }

        @Override
        public Path getLocalPath() {
            return AppCache.getBasePath().resolve("scripts").resolve(getName());
        }

        @Override
        public String toSummary() {
            return url.replace("http://", "")
                    .replace("https://", "")
                    .replace("file://", "")
                    .replace("ssh://", "");
        }

        @Override
        public String toName() {
            return AppI18n.get("gitRepositorySource");
        }
    }

    void checkComplete() throws ValidationException;

    void prepare() throws Exception;

    Path getLocalPath();

    String toSummary();

    String toName();

    default List<ScriptCollectionSourceEntry> listScripts() {
        var availableDialects = ScriptDialects.getSupported();
        var l = new ArrayList<ScriptCollectionSourceEntry>();

        if (!Files.exists(getLocalPath())) {
            return l;
        }

        try {
            Files.walkFileTree(getLocalPath(), new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    var name = file.getFileName().toString();
                    var dialect = availableDialects.stream()
                            .filter(shellDialect -> {
                                return name.endsWith("." + shellDialect.getScriptFileEnding());
                            })
                            .findFirst();
                    if (dialect.isEmpty()) {
                        return FileVisitResult.CONTINUE;
                    }

                    var entry = ScriptCollectionSourceEntry.builder()
                            .name(name)
                            .source(ScriptCollectionSource.this)
                            .dialect(dialect.get())
                            .localFile(file)
                            .build();
                    l.add(entry);

                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            ErrorEventFactory.fromThrowable(e).expected().handle();
        }
        return l;
    }

    static List<Class<?>> getClasses() {
        var l = new ArrayList<Class<?>>();
        l.add(Directory.class);
        l.add(GitRepository.class);
        return l;
    }
}
