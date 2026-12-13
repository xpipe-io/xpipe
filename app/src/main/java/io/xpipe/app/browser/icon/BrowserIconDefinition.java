package io.xpipe.app.browser.icon;

import io.xpipe.app.core.AppResources;

import lombok.Value;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

// One line of an icon list: id | token, token, ... | dark icon [| light icon]
@Value
class BrowserIconDefinition {

    String id;
    List<String> tokens;
    BrowserIconVariant icon;

    static List<BrowserIconDefinition> load(String file) {
        var list = new ArrayList<BrowserIconDefinition>();
        AppResources.with(AppResources.MAIN_MODULE, file, path -> {
            for (var line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
                if (line.isBlank()) {
                    continue;
                }

                var split = line.split("\\|");
                var id = split[0].strip();
                var tokens = Arrays.stream(split[1].split(","))
                        .map(s -> s.strip().toLowerCase(Locale.ROOT))
                        .filter(s -> !s.isEmpty())
                        .toList();
                var darkIcon = "browser/" + split[2].strip();
                var lightIcon = split.length > 3 ? "browser/" + split[3].strip() : darkIcon;
                list.add(new BrowserIconDefinition(id, tokens, new BrowserIconVariant(lightIcon, darkIcon)));
            }
        });
        return list;
    }
}
