package io.xpipe.app.process;

import io.xpipe.app.util.FailableFunction;
import io.xpipe.app.util.OsType;

public interface ElevationFunction {

    static ElevationFunction of(String prefix, FailableFunction<ShellControl, Boolean, Exception> f) {
        return new ElevationFunction() {
            @Override
            public String getPrefix() {
                return prefix;
            }

            @Override
            public boolean isSpecified() {
                return true;
            }

            @Override
            public boolean apply(ShellControl shellControl) throws Exception {
                return f.apply(shellControl);
            }
        };
    }

    static ElevationFunction elevated(String prefix) {
        return new ElevationFunction() {
            @Override
            public String getPrefix() {
                return prefix;
            }

            @Override
            public boolean isSpecified() {
                return true;
            }

            @Override
            public boolean apply(ShellControl shellControl) throws Exception {
                // Sudo might not be installed if we are already root.
                // This still applies on Windows, where elevating checks for administrator rights
                return !shellControl.view().isRoot();
            }
        };
    }

    static ElevationFunction cached(String key, ElevationFunction elevationFunction) {
        return new ElevationFunction() {
            @Override
            public String getPrefix() {
                return elevationFunction.getPrefix();
            }

            @Override
            public boolean isSpecified() {
                return elevationFunction.isSpecified();
            }

            @Override
            public boolean apply(ShellControl shellControl) throws Exception {
                var view = shellControl.view();
                return view.getCachedPredicate(key, () -> {
                    return elevationFunction.apply(shellControl);
                });
            }
        };
    }

    static ElevationFunction none() {
        return new ElevationFunction() {
            @Override
            public String getPrefix() {
                return null;
            }

            @Override
            public boolean isSpecified() {
                return false;
            }

            @Override
            public boolean apply(ShellControl shellControl) {
                return false;
            }
        };
    }

    String getPrefix();

    boolean isSpecified();

    boolean apply(ShellControl shellControl) throws Exception;
}
