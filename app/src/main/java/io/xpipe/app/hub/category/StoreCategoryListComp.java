package io.xpipe.app.hub.category;

import io.xpipe.app.comp.SimpleRegionBuilder;
import io.xpipe.app.comp.base.ScrollComp;
import io.xpipe.app.core.AppFontSizes;
import io.xpipe.app.util.OsType;

import javafx.scene.control.ScrollPane;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;

public class StoreCategoryListComp extends SimpleRegionBuilder {

    private final StoreCategoryWrapper root;

    public StoreCategoryListComp(StoreCategoryWrapper root) {
        this.root = root;
    }

    @Override
    protected Region createSimple() {
        var sp = new ScrollComp(new StoreCategoryComp(root)) {
            @Override
            protected ScrollPane createScrollPane(StackPane content) {
                return new ScrollPane(content) {
                    @Override
                    protected double computeMinHeight(double width) {
                        // Computed within the layout pass, a binding to the content height would only apply one frame later
                        return Math.min(150, content.prefHeight(-1) + 2);
                    }
                };
            }
        };
        sp.style("store-category-bar");
        sp.apply(struc -> {
            struc.setFitToWidth(true);
            if (OsType.ofLocal() == OsType.MACOS) {
                AppFontSizes.lg(struc);
            }
        });
        return sp.build();
    }
}
