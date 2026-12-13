package io.xpipe.app.platform;

import io.xpipe.app.comp.base.PrettyImageHelper;
import io.xpipe.app.core.AppFontSizes;

import javafx.beans.value.ObservableValue;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import atlantafx.base.controls.Spacer;

public class JfxHelper {

    public static Region createNamedEntry(
            ObservableValue<String> nameString, ObservableValue<String> descString, String image) {
        var header = new Label();
        header.textProperty().bind(nameString);
        AppFontSizes.xl(header);
        var desc = new Label();
        desc.textProperty().bind(descString);
        AppFontSizes.xs(desc);
        var text = new VBox(header, new Spacer(), desc);
        text.setAlignment(Pos.CENTER_LEFT);

        if (image == null) {
            return text;
        }

        var size = 40;
        var graphic = PrettyImageHelper.ofFixedSizeSquare(image, size).build();

        var hbox = new HBox(graphic, text);
        hbox.setAlignment(Pos.CENTER_LEFT);
        hbox.setFillHeight(true);
        hbox.setSpacing(10);

        //        graphic.fitWidthProperty().bind(Bindings.createDoubleBinding(() -> header.getHeight() +
        // desc.getHeight() + 2,
        //                header.heightProperty(), desc.heightProperty()));
        //        graphic.fitHeightProperty().bind(Bindings.createDoubleBinding(() -> header.getHeight() +
        // desc.getHeight() + 2,
        //                header.heightProperty(), desc.heightProperty()));

        return hbox;
    }

    // The extra node, e.g. a label, is only included if both fit into the viewport
    public static void scrollIntoView(Node node, Node extra) {
        for (Node p = node.getParent(); p != null; p = p.getParent()) {
            if (!(p instanceof ScrollPane sp) || sp.getContent() == null) {
                continue;
            }

            var content = sp.getContent();
            var viewportHeight = sp.getViewportBounds().getHeight();
            var scrollable = content.getLayoutBounds().getHeight() - viewportHeight;
            if (scrollable <= 0) {
                continue;
            }

            var bounds = content.sceneToLocal(node.localToScene(node.getLayoutBounds()));
            var minY = bounds.getMinY();
            var maxY = bounds.getMaxY();
            if (extra != null) {
                var extraBounds = content.sceneToLocal(extra.localToScene(extra.getLayoutBounds()));
                var unionMinY = Math.min(minY, extraBounds.getMinY());
                var unionMaxY = Math.max(maxY, extraBounds.getMaxY());
                if (unionMaxY - unionMinY <= viewportHeight) {
                    minY = unionMinY;
                    maxY = unionMaxY;
                }
            }

            var margin = Math.clamp((viewportHeight - (maxY - minY)) / 2, 0, 30);
            minY -= margin;
            maxY += margin;

            var range = sp.getVmax() - sp.getVmin();
            var top = (sp.getVvalue() - sp.getVmin()) / range * scrollable;
            double newTop;
            if (minY < top || maxY - minY > viewportHeight) {
                newTop = minY;
            } else if (maxY > top + viewportHeight) {
                newTop = maxY - viewportHeight;
            } else {
                continue;
            }

            newTop = Math.clamp(newTop, 0, scrollable);
            sp.setVvalue(sp.getVmin() + newTop / scrollable * range);
        }
    }

    public static boolean isInFocusedWindow(Node node) {
        return node != null
                && node.getScene() != null
                && node.getScene().getWindow() != null
                && node.getScene().getWindow().isFocused();
    }
}
