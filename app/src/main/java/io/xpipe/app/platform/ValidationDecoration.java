package io.xpipe.app.platform;

import io.xpipe.app.comp.base.TooltipHelper;
import io.xpipe.app.core.AppImages;

import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.value.ChangeListener;
import javafx.beans.value.WeakChangeListener;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.image.ImageView;
import javafx.scene.transform.Transform;

import net.synedra.validatorfx.Decoration;
import net.synedra.validatorfx.GraphicDecorationStackPane;

public class ValidationDecoration implements Decoration {

    private final Node decorationNode;
    private final ChangeListener<Boolean> layoutListenerImpl;
    private final ChangeListener<Boolean> layoutListener;
    private final ChangeListener<Transform> transformListener;
    private ChangeListener<Scene> sceneChangedListener;
    private Node decoratedNode;
    private GraphicDecorationStackPane stack;
    private boolean stackUpdateQueued;

    public ValidationDecoration(String message) {
        decorationNode = createDecorationNode(message);
        decorationNode.setManaged(false);
        layoutListenerImpl = (observable, oldValue, newValue) -> layoutGraphic();
        layoutListener = new WeakChangeListener<>(layoutListenerImpl);
        transformListener = (observable, oldValue, newValue) -> layoutGraphic();
    }

    private static Node createDecorationNode(String message) {
        var tooltip = TooltipHelper.create(new SimpleStringProperty(message));
        var label = new Label();
        label.setGraphic(new ImageView(AppImages.image("decoration-error.png")));
        label.setTooltip(tooltip);
        label.setAlignment(Pos.CENTER);
        return label;
    }

    private static GraphicDecorationStackPane findDecorationPane(Node node) {
        var parent = node.getParent();
        while (parent != null && !(parent instanceof GraphicDecorationStackPane)) {
            parent = parent.getParent();
        }
        return (GraphicDecorationStackPane) parent;
    }

    @Override
    public void add(Node target) {
        decoratedNode = target;
        stack = findDecorationPane(target);
        if (stack != null) {
            attach();
            return;
        }

        if (target.getScene() != null) {
            setupStack(target);
            attach();
            return;
        }

        sceneChangedListener = (observable, oldValue, newValue) -> {
            if (oldValue == null && newValue != null) {
                target.sceneProperty().removeListener(sceneChangedListener);
                sceneChangedListener = null;
                // Could have been removed already
                if (decoratedNode == null) {
                    return;
                }

                stack = findDecorationPane(target);
                if (stack == null) {
                    setupStack(target);
                }
                attach();
            }
        };
        target.sceneProperty().addListener(sceneChangedListener);
    }

    @Override
    public void remove(Node target) {
        if (stack != null) {
            stack.needsLayoutProperty().removeListener(layoutListener);
        }
        if (sceneChangedListener != null) {
            target.sceneProperty().removeListener(sceneChangedListener);
            sceneChangedListener = null;
        }
        target.localToSceneTransformProperty().removeListener(transformListener);
        decoratedNode = null;
        queueStackUpdate();
    }

    private void setupStack(Node target) {
        stack = new GraphicDecorationStackPane();
        var oldRoot = target.getScene().getRoot();
        target.getScene().setRoot(stack);
        stack.getChildren().add(oldRoot);
    }

    private void attach() {
        stack.needsLayoutProperty().removeListener(layoutListener);
        stack.needsLayoutProperty().addListener(layoutListener);
        decoratedNode.localToSceneTransformProperty().removeListener(transformListener);
        decoratedNode.localToSceneTransformProperty().addListener(transformListener);
        layoutGraphic();
    }

    private void layoutGraphic() {
        if (decoratedNode == null || stack == null) {
            return;
        }

        decorationNode.autosize();
        var decorationBounds = decorationNode.getLayoutBounds();
        var targetBounds = decoratedNode.getLayoutBounds();
        var x = targetBounds.getMinX() - decorationBounds.getWidth() / 2.0;
        var y = targetBounds.getMinY() - decorationBounds.getHeight() / 2.0;
        var stackBounds = stack.sceneToLocal(decoratedNode.localToScene(targetBounds));
        decorationNode.setLayoutX(Math.round(x + stackBounds.getMinX()));
        decorationNode.setLayoutY(Math.round(y + stackBounds.getMinY()));
        queueStackUpdate();
    }

    private void queueStackUpdate() {
        if (stackUpdateQueued) {
            return;
        }

        stackUpdateQueued = true;
        Platform.runLater(() -> {
            stackUpdateQueued = false;
            updateStackChildren();
        });
    }

    private void updateStackChildren() {
        if (stack == null) {
            return;
        }

        var shouldBeThere = decoratedNode != null && decoratedNode.getScene() != null && isTargetVisible();
        var isThere = stack.getChildren().contains(decorationNode);
        if (shouldBeThere && !isThere) {
            stack.getChildren().add(decorationNode);
        } else if (!shouldBeThere && isThere) {
            stack.getChildren().remove(decorationNode);
        }
    }

    private boolean isTargetVisible() {
        var node = decoratedNode;
        while (node != null) {
            if (!node.isVisible()) {
                return false;
            }
            node = node.getParent();
        }
        return true;
    }
}
