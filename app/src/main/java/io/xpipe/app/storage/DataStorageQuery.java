package io.xpipe.app.storage;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public class DataStorageQuery {

    public static List<DataStoreEntry> queryEntry(String globInput) {
        var found = queryEntry("**", globInput, "*", false);
        if (found.size() > 1) {
            var narrowPath = found.stream()
                    .filter(dataStoreEntry -> DataStorage.get()
                            .getStorePath(dataStoreEntry)
                            .toString()
                            .equalsIgnoreCase(globInput))
                    .toList();
            if (narrowPath.size() >= 1) {
                return narrowPath;
            }

            var narrowName = found.stream()
                    .filter(dataStoreEntry -> dataStoreEntry.getName().equalsIgnoreCase(globInput))
                    .toList();
            if (narrowName.size() >= 1) {
                return narrowName;
            }
        }
        return found;
    }

    public static List<DataStoreCategory> queryCategory(String categoryGlobFilter) {
        if (DataStorage.get() == null) {
            return List.of();
        }

        var catMatcher = compileSearchPattern(categoryGlobFilter, true);

        List<DataStoreCategory> found = new ArrayList<>();
        for (DataStoreCategory cat : DataStorage.get().getStoreCategories()) {
            var c = DataStorage.get().getStorePath(cat).toString();
            if (!catMatcher.matcher(c).matches()) {
                continue;
            }

            found.add(cat);
        }
        return found;
    }

    public static List<DataStoreEntry> queryEntry(String categoryGlobFilter, String connectionGlobFilter, String typeGlobFilter, boolean exact) {
        if (DataStorage.get() == null) {
            return List.of();
        }

        var catMatcher = compileSearchPattern(categoryGlobFilter, exact);
        var conMatcher = compileSearchPattern(connectionGlobFilter, exact);
        var typeMatcher = compileSearchPattern(typeGlobFilter, exact);

        List<DataStoreEntry> found = new ArrayList<>();
        for (DataStoreEntry storeEntry : DataStorage.get().getStoreEntries()) {
            if (!storeEntry.getValidity().isUsable()) {
                continue;
            }

            var name = DataStorage.get().getStorePath(storeEntry).toString();
            if (!conMatcher.matcher(name).matches()) {
                continue;
            }

            var cat = DataStorage.get()
                    .getStoreCategoryIfPresent(storeEntry.getCategoryUuid())
                    .orElse(null);
            if (cat == null) {
                continue;
            }

            var c = DataStorage.get().getStorePath(cat).toString();
            if (!catMatcher.matcher(c).matches()) {
                continue;
            }

            if (!typeMatcher
                    .matcher(storeEntry.getProvider().getId().toLowerCase(Locale.ROOT))
                    .matches()) {
                continue;
            }

            found.add(storeEntry);
        }
        return found;
    }

    public static String toRegex(String globPattern) {
        // https://stackoverflow.com/a/17369948/6477761
        StringBuilder sb = new StringBuilder(globPattern.length());
        int inGroup = 0;
        int inClass = 0;
        int firstIndexInClass = -1;
        char[] arr = globPattern.toCharArray();
        for (int i = 0; i < arr.length; i++) {
            char ch = arr[i];
            switch (ch) {
                case '\\':
                    if (++i >= arr.length) {
                        sb.append('\\');
                    } else {
                        char next = arr[i];
                        switch (next) {
                            case ',':
                                // escape not needed
                                break;
                            case 'Q':
                            case 'E':
                                // extra escape needed
                                sb.append('\\');
                            default:
                                sb.append('\\');
                        }
                        sb.append(next);
                    }
                    break;
                case '*':
                    if (inClass != 0) {
                        sb.append('*');
                    } else if (i + 1 < arr.length && arr[i + 1] == '*') {
                        // Handled here instead of replacing it beforehand so that no input character is reinterpreted
                        sb.append(".*");
                        i++;
                    } else {
                        sb.append("[^/]*");
                    }
                    break;
                case '?':
                    if (inClass == 0) {
                        sb.append('.');
                    } else {
                        sb.append('?');
                    }
                    break;
                case '[':
                    inClass++;
                    firstIndexInClass = i + 1;
                    sb.append('[');
                    break;
                case ']':
                    inClass--;
                    sb.append(']');
                    break;
                case '.':
                case '(':
                case ')':
                case '+':
                case '|':
                case '^':
                case '$':
                case '@':
                case '%':
                    if (inClass == 0 || (firstIndexInClass == i && ch == '^')) {
                        sb.append('\\');
                    }
                    sb.append(ch);
                    break;
                case '!':
                    if (firstIndexInClass == i) {
                        sb.append('^');
                    } else {
                        sb.append('!');
                    }
                    break;
                case '{':
                    inGroup++;
                    sb.append('(');
                    break;
                case '}':
                    inGroup--;
                    sb.append(')');
                    break;
                case ',':
                    if (inGroup > 0) {
                        sb.append('|');
                    } else {
                        sb.append(',');
                    }
                    break;
                default:
                    sb.append(ch);
            }
        }
        return sb.toString();
    }

    private static Pattern compileSearchPattern(String globPattern, boolean exact) {
        var complexGlob = !globPattern.isEmpty() && !globPattern.equals("*") && !globPattern.equals("**");
        if (!complexGlob) {
            return Pattern.compile(toRegex(globPattern));
        }

        try {
            return Pattern.compile(toRegex(exact ? globPattern.toLowerCase(Locale.ROOT) : "**" + globPattern.toLowerCase(Locale.ROOT) + "**"));
        } catch (Throwable e) {
            // Invalid patterns are matched literally, but should still match in the same places as valid ones
            var quoted = Pattern.quote(globPattern.toLowerCase(Locale.ROOT));
            return Pattern.compile(exact ? quoted : ".*" + quoted + ".*");
        }
    }
}
