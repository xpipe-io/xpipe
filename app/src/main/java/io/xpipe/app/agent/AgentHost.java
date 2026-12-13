package io.xpipe.app.agent;

import io.xpipe.app.process.ShellControl;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.ShellStore;
import io.xpipe.app.util.FilePath;

import lombok.Value;

@Value
public class AgentHost {

    DataStoreEntryRef<ShellStore> proxy;
    FilePath directory;

    public boolean supportsLocalSandbox() throws Exception {
        return AgentProxyManager.supportsLocalSandbox(getShellControl());
    }

    public ShellControl getShellControl() throws Exception {
        return AgentProxyManager.getShellControl(proxy);
    }

    public FilePath resolve(String... parts) {
        return directory.join(parts);
    }

    public FilePath writeFile(String content, String... parts) throws Exception {
        var file = resolve(parts);
        var sc = getShellControl();
        if (parts.length > 1) {
            sc.view().mkdir(file.getParent());
        }
        sc.view().writeTextFile(file, content);
        return file;
    }
}
