package io.xpipe.app.prefs;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.SimpleRegionBuilder;
import io.xpipe.app.comp.base.ButtonComp;
import io.xpipe.app.comp.base.TooltipHelper;
import io.xpipe.app.comp.base.VerticalComp;
import io.xpipe.app.platform.DerivedObservableList;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.platform.Listeners;
import javafx.beans.binding.Bindings;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.value.ObservableValue;
import javafx.event.ActionEvent;
import javafx.geometry.Pos;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.List;

public class PrefsCapabilitiesComp extends SimpleRegionBuilder {

    public static VBox withPaneBelow(Region region, ObservableValue<? extends PrefsCapabilityProvider> prop) {
        var caps = new PrefsCapabilitiesComp(prop).build();
        var vbox = new VBox(region, caps);
        vbox.setSpacing(10);
        return vbox;
    }

    public static VBox withPaneBelow(Region region, PrefsCapabilitiesComp comp) {
        var vbox = new VBox(region, comp.build());
        vbox.setSpacing(10);
        return vbox;
    }

    public static BaseRegionBuilder<?, ?> withPaneBelow(BaseRegionBuilder<?, ?> b, ObservableValue<? extends PrefsCapabilityProvider> prop) {
        var caps = new PrefsCapabilitiesComp(prop);
        var vbox = new VerticalComp(List.of(b, caps));
        vbox.apply(vBox -> vBox.setSpacing(10));
        return vbox;
    }

    public static BaseRegionBuilder<?, ?> withPaneBelow(BaseRegionBuilder<?, ?> b, PrefsCapabilitiesComp comp) {
        var vbox = new VerticalComp(List.of(b, comp));
        vbox.apply(vBox -> vBox.setSpacing(10));
        return vbox;
    }

    private final ObservableValue<? extends PrefsCapabilityProvider> provider;
    private final List<ObservableValue<?>> observables;

    public PrefsCapabilitiesComp(ObservableValue<? extends PrefsCapabilityProvider> provider) {
        this.provider = provider;
        this.observables = List.of();
    }

    public PrefsCapabilitiesComp(ObservableValue<? extends PrefsCapabilityProvider> provider, List<ObservableValue<?>> observables) {
        this.provider = provider;
        this.observables = observables;
    }

    @Override
    protected Region createSimple() {
        var hbox = new FlowPane();
        hbox.setHgap(8);
        hbox.setVgap(8);
        hbox.setAlignment(Pos.CENTER_LEFT);
        // Don't take up space if a provider has no capabilities
        hbox.managedProperty().bind(Bindings.isNotEmpty(hbox.getChildren()));
        hbox.visibleProperty().bind(hbox.managedProperty());

        // The global prefs listeners only hold the property weakly, the node keeps it alive
        var prop = new SimpleObjectProperty<PrefsCapabilities>();
        hbox.getProperties().put(PrefsCapabilitiesComp.class, prop);
        var providerValue = provider;
        Listeners.subscribeWeak(prop, providerValue, (p, v) -> {
            p.set(v != null ? v.getCapabilities() : null);
        });

        var l = DerivedObservableList.<PrefsCapability>arrayList(true);
        prop.subscribe(caps -> {
            l.setContent(caps != null ? caps.getCapabilities() : List.of());
        });

        for (ObservableValue<?> observable : observables) {
            Listeners.listenWeak(prop, observable, (p, o) -> {
                var currentProvider = providerValue.getValue();
                p.set(null);
                if (currentProvider != null) {
                    p.set(currentProvider.getCapabilities());
                }
            });
        }

        Listeners.subscribeList(l.getList(), (capList) -> {
            hbox.getChildren().clear();
            for (var cap : capList) {
                var comp = createBadge(cap);
                var r = comp.build();
                hbox.getChildren().add(r);
            }
        });

        return hbox;
    }

    private BaseRegionBuilder<?, ?> createBadge(PrefsCapability val) {
        var g = switch (val.getType()) {
            case SUPPORTED -> {
                var graphic = new LabelGraphic.IconGraphic("mdi2c-check", "inner-icon");
                var border = new LabelGraphic.IconGraphic("mdi2s-square-rounded-outline", "outer-icon");
                var stack = new LabelGraphic.IconStackGraphic(List.of(border, graphic));
                yield stack;
            }
            case UNSUPPORTED -> {
                var graphic = new LabelGraphic.IconGraphic("mdi2l-lightning-bolt", "inner-icon");
                var border = new LabelGraphic.IconGraphic("mdi2s-square-rounded-outline", "outer-icon");
                var stack = new LabelGraphic.IconStackGraphic(List.of(border, graphic));
                yield stack;
            }
            case WARNING -> {
                var graphic = new LabelGraphic.IconGraphic("mdi2e-exclamation-thick", "inner-icon");
                var border = new LabelGraphic.IconGraphic("mdi2s-square-rounded-outline", "outer-icon");
                var stack = new LabelGraphic.IconStackGraphic(List.of(border, graphic));
                yield stack;
            }
        };
        var styleClass = switch (val.getType()) {
            case SUPPORTED -> "success-badge";
            case UNSUPPORTED -> "failure-badge";
            case WARNING -> "warning-badge";
        };
        // Not installed on the button so that it is only shown on click
        var tooltip = TooltipHelper.create(val.getDescription());
        var button = new ButtonComp(val.getName(), g, null);
        button.style(styleClass);
        button.apply(struc -> struc.addEventHandler(ActionEvent.ACTION, event -> {
            if (tooltip.isShowing()) {
                tooltip.hide();
                return;
            }

            var bounds = struc.localToScreen(struc.getBoundsInLocal());
            if (bounds != null) {
                tooltip.show(struc, bounds.getMinX(), bounds.getMaxY());
            }
        }));
        button.apply(struc -> struc.addEventHandler(MouseEvent.MOUSE_EXITED, event -> {
            if (tooltip.isShowing()) {
                tooltip.hide();
            }
        }));
        button.apply(struc -> struc.setFocusTraversable(false));
        button.maxHeight(100);
        button.minWidth(Region.USE_PREF_SIZE);
        button.style("prefs-capability-badge");
        return button;
    }
}
