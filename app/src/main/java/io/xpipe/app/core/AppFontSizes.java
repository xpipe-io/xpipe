package io.xpipe.app.core;

import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.util.OsType;

import javafx.scene.Node;

import lombok.AllArgsConstructor;
import lombok.Value;

import java.util.List;
import java.util.Map;

@Value
@AllArgsConstructor
public class AppFontSizes {

    public static final AppFontSizes BASE_10 = ofBase("10");
    public static final AppFontSizes BASE_10_5 = ofBase("10.5");
    public static final AppFontSizes BASE_11 = ofBase("11");

    private static final List<String> STYLE_CLASSES =
            List.of("font-xs", "font-sm", "font-base", "font-lg", "font-xl", "font-xxl", "font-xxxl", "font-title");
    // -1.0pt
    String xs;
    // -0.5pt
    String sm;
    // 0pt
    String base;
    // +0.5pt
    String lg;
    // +1.0pt
    String xl;
    // +2.0pt
    String xxl;
    // +3.0pt
    String xxxl;
    // +7.0pt
    String title;

    public static void xs(Node node) {
        setStyleClass(node, "font-xs");
    }

    public static void sm(Node node) {
        setStyleClass(node, "font-sm");
    }

    public static void base(Node node) {
        setStyleClass(node, "font-base");
    }

    public static void lg(Node node) {
        setStyleClass(node, "font-lg");
    }

    public static void xl(Node node) {
        setStyleClass(node, "font-xl");
    }

    public static void xxl(Node node) {
        setStyleClass(node, "font-xxl");
    }

    public static void xxxl(Node node) {
        setStyleClass(node, "font-xxxl");
    }

    public static void title(Node node) {
        setStyleClass(node, "font-title");
    }

    public static boolean hasSize(Node node) {
        return node.getStyleClass().stream().anyMatch(STYLE_CLASSES::contains);
    }

    private static void setStyleClass(Node node, String styleClass) {
        node.getStyleClass().removeIf(s -> !s.equals(styleClass) && STYLE_CLASSES.contains(s));
        if (!node.getStyleClass().contains(styleClass)) {
            node.getStyleClass().add(styleClass);
        }
    }

    public static AppFontSizes getEffective() {
        if (AppPrefs.get() == null) {
            return getDefault();
        }

        var theme = AppPrefs.get().theme().getValue();
        return theme != null ? theme.getFontSizes().get() : getDefault();
    }

    // Don't use relative em font sizes in stylesheets, they make the JavaFX font lookup extremely slow in nested layouts
    public String toStylesheet() {
        var values = Map.of(
                "xs", xs, "sm", sm, "base", base, "lg", lg, "xl", xl, "xxl", xxl, "xxxl", xxxl, "title", title);
        var builder = new StringBuilder();
        for (var c : STYLE_CLASSES) {
            builder.append(".")
                    .append(c)
                    .append(" { -fx-font-size: ")
                    .append(values.get(c.substring("font-".length())))
                    .append("pt; }\n");
        }

        // The prefs use larger option sizes. These selectors are more specific than the size classes set by OptionsComp
        appendRule(builder, ".prefs-container .options-comp .name", xl);
        appendRule(builder, ".prefs-container .options-comp .description", base);
        // Only replace the default content size, not sizes that the content comp set itself
        appendRule(builder, ".prefs-container .options-comp .options-content.font-sm", base);
        appendRule(builder, ".prefs-container > .title-header", title);
        return builder.toString();
    }

    private static void appendRule(StringBuilder builder, String selector, String size) {
        builder.append(selector).append(" { -fx-font-size: ").append(size).append("pt; }\n");
    }

    public static AppFontSizes ofBase(String base) {
        if (base.contains(".")) {
            var l = Integer.parseInt(base.split("\\.")[0]);
            var r = "." + base.split("\\.")[1];
            return new AppFontSizes(
                    (l - 1) + r, l + "", base, (l + 1) + "", (l + 1) + r, (l + 2) + r, (l + 3) + r, (l + 7) + r);
        } else {
            var l = Integer.parseInt(base);
            return new AppFontSizes(
                    (l - 1) + "", (l - 1) + ".5", l + "", l + ".5", l + 1 + "", l + 2 + "", l + 3 + "", l + 7 + "");
        }
    }

    private static AppFontSizes interFontSize(AppFontSizes s) {
        if (s == BASE_10) {
            return BASE_10;
        } else if (s == BASE_10_5) {
            return BASE_10_5;
        } else if (s == BASE_11) {
            return BASE_10_5;
        } else {
            return s;
        }
    }

    public static AppFontSizes forOs(AppFontSizes windows, AppFontSizes linux, AppFontSizes mac) {
        var inter = AppPrefs.get() != null && !AppPrefs.get().useSystemFont().getValue();
        var r =
                switch (OsType.ofLocal()) {
                    case OsType.Linux ignored -> linux;
                    case OsType.MacOs ignored -> mac;
                    case OsType.Windows ignored -> windows;
                };
        return inter ? interFontSize(r) : r;
    }

    public static AppFontSizes getDefault() {
        return forOs(AppFontSizes.BASE_10_5, AppFontSizes.BASE_10_5, AppFontSizes.BASE_10);
    }
}
