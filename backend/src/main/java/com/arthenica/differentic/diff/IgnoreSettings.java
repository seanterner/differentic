package com.arthenica.differentic.diff;

import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/** The enabled Ignore categories. All are off by default. */
public record IgnoreSettings(Set<IgnoreCategory> enabled) {

    public static final IgnoreSettings NONE = new IgnoreSettings(Set.of());

    public IgnoreSettings {
        enabled = enabled.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(enabled));
    }

    public static IgnoreSettings of(IgnoreCategory... categories) {
        return new IgnoreSettings(categories.length == 0 ? Set.of() : EnumSet.copyOf(List.of(categories)));
    }

    public static IgnoreSettings of(Collection<IgnoreCategory> categories) {
        return new IgnoreSettings(categories.isEmpty() ? Set.of() : EnumSet.copyOf(categories));
    }

    public boolean ignores(IgnoreCategory category) {
        return enabled.contains(category);
    }

    /** Enabled categories in declaration order. */
    public List<IgnoreCategory> ordered() {
        return enabled.isEmpty() ? List.of() : List.copyOf(EnumSet.copyOf(enabled));
    }
}
