package io.xpipe.app.issue;

import io.xpipe.app.core.AppProperties;
import io.xpipe.app.core.mode.AppOperationMode;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.update.AppDistributionType;
import io.xpipe.app.util.LicenseProvider;
import io.xpipe.app.util.LicenseRequiredException;
import io.xpipe.app.util.OsType;
import lombok.Builder;
import lombok.Value;
import lombok.With;
import org.apache.commons.lang3.exception.ExceptionUtils;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

@Value
@Builder
public class ErrorReportData {

    @With
    String userFeedback;
    String userContact;
    String rawThrowable;
    String description;
    Instant date;
    String build;
    String version;
    String arch;
    String dist;
    String osType;
    String osName;
    boolean hasLicense;
    boolean apiEnabled;
    boolean developerMode;
    boolean diagnostics;
    boolean inShutdown;
    boolean inShutdownHook;
    boolean inStartup;
    boolean initialLaunch;
    boolean licenseRequired;
    String localShell;
    boolean logs;
    boolean omitted;
    boolean staging;
    boolean terminal;
    boolean unhandled;
    String updateChannel;
    String originId;

    @With
    List<Path> attachments;

    public static ErrorReportData of(ErrorEvent e, Throwable t) {
        var exString = t != null ? ExceptionUtils.getStackTrace(t) : null;
        if (exString != null) {
            // The localized license message is not useful in reports, the feature id is enough.
            // Wrapping exceptions can also contain the message, so all occurrences are replaced
            for (var throwable : ExceptionUtils.getThrowableList(t)) {
                if (throwable instanceof LicenseRequiredException lre && lre.getMessage() != null && lre.getFeature() != null) {
                    exString = exString.replace(lre.getMessage(), lre.getFeature().getId());
                }
            }
        }
        var props = AppProperties.get();
        var prefs = AppPrefs.get();
        return ErrorReportData.builder()
                .userFeedback(e.getUserReport())
                .userContact(e.getEmail())
                .rawThrowable(exString)
                // Descriptions can contain details like paths and host names, just like the cleared exception messages.
                // Without an exception, the description is the only content of the report though
                .description(e.isShouldSendDiagnostics() || e.getThrowable() == null ? e.getDescription() : null)
                .date(Instant.now())
                .build(props != null ? props.getBuildUuid().toString() : "unknown")
                .version(props != null ? props.getVersion() : "unknown")
                .arch(props != null ? props.getArch() : "unknown")
                .dist(AppDistributionType.get().getId())
                .osType(OsType.ofLocal().getId())
                .osName(System.getProperty("os.name"))
                .hasLicense(LicenseProvider.get() != null && LicenseProvider.get().hasPaidLicense())
                .apiEnabled(prefs != null
                        ? prefs.enableHttpApi().getValue()
                        : false)
                .developerMode(prefs != null
                        ? prefs.developerMode().getValue()
                        : false)
                .diagnostics(e.isShouldSendDiagnostics())
                .inShutdown(AppOperationMode.isInShutdown())
                .inShutdownHook(AppOperationMode.isInShutdownHook())
                .inStartup(AppOperationMode.isInStartup())
                .initialLaunch(props != null && props.isInitialLaunch())
                .licenseRequired(e.getThrowable() instanceof LicenseRequiredException)
                .localShell(prefs != null && prefs.localShellDialect().getValue() != null
                        ? prefs.localShellDialect().getValue().getId()
                        : "unknown")
                .logs(e.isShouldSendDiagnostics() && e.getAttachments().size() > 0)
                .omitted(e.isOmitted())
                .staging(props != null && props.isStaging())
                .terminal(e.isTerminal())
                .unhandled(e.isUnhandled())
                .updateChannel(prefs != null ? prefs.updateChannel().getValue().getApiValue() : null)
                .originId(props != null ? props.getUuid().toString() : "unknown")
                .attachments(e.getAttachments())
                .build();
    }
}
