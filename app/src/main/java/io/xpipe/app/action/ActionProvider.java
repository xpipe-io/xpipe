package io.xpipe.app.action;

import io.xpipe.app.ext.ModuleLayerLoader;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.issue.TrackEvent;

import java.util.*;

public interface ActionProvider {

    List<ActionProvider> ALL = new ArrayList<>();

    static ActionProvider byId(String id) {
        return ALL.stream()
                .filter(p -> p.getId() != null && p.getId().equals(id))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("No action provider found for ID " + id));
    }

    static void initProviders() {
        TrackEvent.trace("Starting action provider initialization");
        for (ActionProvider actionProvider : ALL) {
            try {
                actionProvider.init();
            } catch (Throwable t) {
                ErrorEventFactory.fromThrowable(t).handle();
            }
        }
        TrackEvent.trace("Finished action provider initialization");
    }

    default void init() {}

    default String getId() {
        return null;
    }

    @SuppressWarnings("unchecked")
    default Optional<Class<? extends AbstractAction>> getActionClass() {
        return Arrays.stream(getClass().getDeclaredClasses())
                .filter(aClass -> AbstractAction.class.isAssignableFrom(aClass))
                .findFirst()
                .map(aClass -> (Class<? extends AbstractAction>) aClass);
    }

    class Loader implements ModuleLayerLoader {

        @Override
        public void init(ModuleLayer layer) {
            ALL.addAll(ServiceLoader.load(layer, ActionProvider.class).stream()
                    .sorted(Comparator.comparing(p -> p.type().getModule().getName()))
                    .map(p -> p.get())
                    .toList());
        }
    }
}
