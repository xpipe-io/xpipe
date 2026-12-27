package io.xpipe.app.comp.base;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.SimpleRegionBuilder;
import io.xpipe.app.util.GlobalTimer;

import javafx.application.Platform;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;

import lombok.AllArgsConstructor;

import java.lang.ref.WeakReference;
import java.time.Duration;
import java.util.function.Supplier;

@AllArgsConstructor
public class DelayedInitComp extends SimpleRegionBuilder {

    private final BaseRegionBuilder<?, ?> comp;
    private final Supplier<Boolean> condition;

    @Override
    protected Region createSimple() {
        var stack = new StackPane();
        // Weak so that the timer stops polling once the stack has been discarded
        var stackRef = new WeakReference<>(stack);
        GlobalTimer.scheduleUntil(Duration.ofMillis(10), true, () -> {
            if (stackRef.get() == null) {
                return true;
            }

            if (!condition.get()) {
                return false;
            }

            Platform.runLater(() -> {
                var s = stackRef.get();
                if (s != null) {
                    var r = comp.build();
                    s.getChildren().add(r);
                    // The stack can receive the focus before the content exists
                    if (s.isFocused()) {
                        r.requestFocus();
                    }
                }
            });
            return true;
        });
        stack.focusedProperty().addListener((observable, oldValue, newValue) -> {
            if (newValue && !stack.getChildren().isEmpty()) {
                stack.getChildren().getFirst().requestFocus();
            }
        });
        return stack;
    }
}
