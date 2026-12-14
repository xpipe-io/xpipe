package io.xpipe.app.rdp;

import io.xpipe.app.core.AppSystemInfo;
import io.xpipe.app.platform.OptionsBuilder;

import javafx.beans.property.Property;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.experimental.SuperBuilder;
import lombok.extern.jackson.Jacksonized;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

@JsonTypeName("msrdc")
@Jacksonized
@SuperBuilder(toBuilder = true)
public class MsrdcRdpClient extends MicrosoftRdpClient {

    @SuppressWarnings("unused")
    public static MsrdcRdpClient createDefault() {
        return MsrdcRdpClient.builder().useSystemDisplayScale(true).build();
    }

    @SuppressWarnings("unused")
    public static OptionsBuilder createOptions(Property<MsrdcRdpClient> property) {
        return MicrosoftRdpClient.createSharedOptions(property);
    }

    @Override
    public String getWebsite() {
        return "https://learn.microsoft.com/en-us/previous-versions/remote-desktop-client/connect-windows-cloud-services?tabs=windows-msrdc-msi";
    }

    @Override
    protected List<Path> getActiveXLibrarySearchPaths() {
        return List.of(
                AppSystemInfo.ofWindows().getLocalAppData().resolve("Apps", "Remote Desktop", "rdclientax.dll"),
                AppSystemInfo.ofWindows().getProgramFiles().resolve("Remote Desktop", "rdclientax.dll"));
    }

    @Override
    protected Path getActiveXLibrary() {
        var paths = getActiveXLibrarySearchPaths();
        return paths.stream().filter(Files::isRegularFile).findFirst().orElse(paths.getLast());
    }

    @Override
    protected boolean requestsNewOutputPresenter() {
        return true;
    }
}
