package com.snapsort.category;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Default category colors: the same fixed 8-color order as the front end (frontend/src/lib/palette.js) and
 * migration V3. A new category takes the first color the user isn't using yet.
 */
public final class CategoryPalette {

    public static final List<String> COLORS = List.of(
            "#2a78d6", "#eb6834", "#1baf7a", "#eda100", "#e87ba4", "#008300", "#6250d6", "#e34948");

    private CategoryPalette() {
    }

    public static String next(Collection<String> usedColors) {
        Set<String> used = usedColors.stream().filter(c -> c != null)
                .map(c -> c.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
        return COLORS.stream().filter(c -> !used.contains(c)).findFirst()
                .orElse(COLORS.get(used.size() % COLORS.size()));
    }
}
