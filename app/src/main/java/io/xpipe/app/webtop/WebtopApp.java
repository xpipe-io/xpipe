package io.xpipe.app.webtop;

import lombok.Getter;

import java.util.Arrays;
import java.util.Optional;

@Getter
public enum WebtopApp {
    ONE_PASSWORD("1password"),
    AGY("antigravityCli", "agy"),
    AWS("aws"),
    BITWARDEN("bitwarden"),
    CLAUDE_CODE("claudeCode", "claude-code"),
    CODEX("codexCli", "codex"),
    COPILOT("copilotCli", "copilot"),
    GHOSTTY("ghostty"),
    GROK("grokCli", "grok"),
    KITTY("kitty"),
    HASHICORP_VAULT("hashicorpVault", "hashicorp-vault"),
    KEEPASSXC("keePassXc", "keepassxc"),
    KEEPER("keeper"),
    KUBECTL("kubectl"),
    HCLOUD("hetznerCloud", "hcloud"),
    HERMES("hermesAgent", "hermes"),
    HERDR("herdr"),
    JUNIE("junie"),
    NETBIRD("netbird", "netbird", true),
    WIREGUARD("wireguard", "wireguard", true),
    OPENBAO("openBao", "openbao"),
    OPENCODE("openCode", "opencode"),
    PI("piAgent", "pi"),
    PROTON_PASS("protonPass", "proton-pass"),
    QWEN_CODE("qwenCode", "qwen-code"),
    TAILSCALE("tailscale", "tailscale", true),
    TELEPORT("teleport"),
    TMUX("tmux"),
    VSCODE("vscode"),
    VSCODIUM("vsCodium", "vscodium"),
    WARP("warp"),
    WARP_AGENT("warpAgentCli", "warp-agent-cli"),
    WEZTERM("wezterm"),
    ZED("zed"),
    ZELLIJ("zellij");

    public static Optional<WebtopApp> fromString(String value) {
        return Arrays.stream(WebtopApp.values())
                .filter(webtopApp -> webtopApp.getId().equals(value))
                .findFirst();
    }

    private final String translationKey;
    private final String id;
    private final boolean requiresRestart;

    WebtopApp(String translationKey) {
        this(translationKey, translationKey);
    }

    WebtopApp(String translationKey, String id) {
        this(translationKey, id, false);
    }

    WebtopApp(String translationKey, String id, boolean requiresRestart) {
        this.translationKey = translationKey;
        this.id = id;
        this.requiresRestart = requiresRestart;
    }
}
