package io.xpipe.app.rdp;

import io.xpipe.app.core.AppSystemInfo;
import io.xpipe.app.platform.OptionsBuilder;

import javafx.beans.property.Property;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.experimental.SuperBuilder;
import lombok.extern.jackson.Jacksonized;

import java.nio.file.Path;

@JsonTypeName("mstsc")
@Jacksonized
@SuperBuilder(toBuilder = true)
public class MstscRdpClient extends MicrosoftRdpClient {

    @SuppressWarnings("unused")
    public static MstscRdpClient createDefault() {
        return MstscRdpClient.builder().useSystemDisplayScale(true).build();
    }

    @SuppressWarnings("unused")
    static OptionsBuilder createOptions(Property<MstscRdpClient> property) {
        return MicrosoftRdpClient.createSharedOptions(property);
    }

    @Override
    protected Path getActiveXLibrary() {
        return AppSystemInfo.ofWindows().getSystemRoot().resolve("System32", "mstscax.dll");
    }

    @Override
    public String getWebsite() {
        return "https://learn.microsoft.com/en-us/windows-server/administration/windows-commands/mstsc";
    }
}
