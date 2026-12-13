package io.xpipe.app.platform;

import io.xpipe.app.core.AppI18n;
import io.xpipe.app.prefs.AppPrefs;

import javafx.geometry.Side;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.control.skin.ComboBoxListViewSkin;
import javafx.scene.control.skin.ComboBoxPopupControl;
import javafx.scene.control.skin.MenuButtonSkin;
import javafx.scene.control.skin.MenuButtonSkinBase;

import lombok.SneakyThrows;

public class MenuHelper {

    @SneakyThrows
    public static <T> ComboBoxListViewSkin<T> fixComboBoxSkin(ComboBoxListViewSkin<T> skin) {
        var m = ComboBoxPopupControl.class.getDeclaredMethod("getPopup");
        m.setAccessible(true);
        var popup = (PopupControl) m.invoke(skin);
        popup.setAutoHide(!AppPrefs.get().limitedTouchscreenMode().get());
        // Since JDK-8388304, the orientation change in the skin's popup show no longer applies CSS immediately,
        // so the list would be sized from unstyled cells
        skin.getSkinnable().addEventHandler(ComboBoxBase.ON_SHOWING, e -> {
            popup.getScene().setNodeOrientation(skin.getSkinnable().getEffectiveNodeOrientation());
            popup.getScene().getRoot().applyCss();
        });
        return skin;
    }

    @SneakyThrows
    public static MenuButton createMenuButton() {
        var mb = new MenuButton();
        var skin = new MenuButtonSkin(mb);
        mb.setSkin(skin);
        var field = MenuButtonSkinBase.class.getDeclaredField("popup");
        field.setAccessible(true);
        var popup = (PopupControl) field.get(skin);
        popup.setAutoHide(!AppPrefs.get().limitedTouchscreenMode().get());
        return mb;
    }

    @SneakyThrows
    public static <T> ComboBox<T> createComboBox() {
        var cb = new ComboBox<T>();
        var skin = new ComboBoxListViewSkin<>(cb);
        fixComboBoxSkin(skin);
        cb.setSkin(skin);
        return cb;
    }

    public static MenuItem createMenuItem(LabelGraphic graphic, String nameKey) {
        var i = new MenuItem();
        i.textProperty().bind(AppI18n.observable(nameKey));
        i.setGraphic(graphic.createGraphicNode());
        return i;
    }

    public static void show(ContextMenu contextMenu, Node ref, Side side) {
        if (!contextMenu.isShowing()) {
            // Prevent NPE in show()
            if (contextMenu.getScene() == null || ref == null || ref.getScene() == null) {
                return;
            }
            contextMenu.show(ref, side, 0, 0);
        }
    }
}
