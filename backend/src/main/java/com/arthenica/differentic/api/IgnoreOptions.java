package com.arthenica.differentic.api;

import com.arthenica.differentic.diff.IgnoreCategory;
import com.arthenica.differentic.diff.IgnoreSettings;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.annotation.JsonDeserialize;
import java.util.EnumSet;
import java.util.Set;

/**
 * The four independent Ignore settings. In a request each one is optional and an omitted or
 * {@code null} value means {@code false} and any other non-boolean value is rejected; a response always
 * carries all four effective values.
 */
@Schema(description = "Independent Ignore settings. In a request, an omitted or null setting is false.")
public record IgnoreOptions(
        @Schema(description = "Ignore whitespace differences.", defaultValue = "false") @JsonDeserialize(using = StrictJson.Flag.class)
                Boolean whitespace,
        @Schema(description = "Ignore letter case differences.", defaultValue = "false") @JsonProperty("case")
                @JsonDeserialize(using = StrictJson.Flag.class)
                Boolean letterCase,
        @Schema(description = "Ignore punctuation differences.", defaultValue = "false") @JsonDeserialize(using = StrictJson.Flag.class)
                Boolean punctuation,
        @Schema(description = "Ignore heading and list numbering differences.", defaultValue = "false")
                @JsonDeserialize(using = StrictJson.Flag.class)
                Boolean numbering) {

    IgnoreSettings toSettings() {
        Set<IgnoreCategory> enabled = EnumSet.noneOf(IgnoreCategory.class);
        if (Boolean.TRUE.equals(whitespace)) {
            enabled.add(IgnoreCategory.WHITESPACE);
        }
        if (Boolean.TRUE.equals(letterCase)) {
            enabled.add(IgnoreCategory.CASE);
        }
        if (Boolean.TRUE.equals(punctuation)) {
            enabled.add(IgnoreCategory.PUNCTUATION);
        }
        if (Boolean.TRUE.equals(numbering)) {
            enabled.add(IgnoreCategory.NUMBERING);
        }
        return IgnoreSettings.of(enabled);
    }

    static IgnoreOptions from(Iterable<IgnoreCategory> enabled) {
        boolean whitespace = false, letterCase = false, punctuation = false, numbering = false;
        for (IgnoreCategory category : enabled) {
            switch (category) {
                case WHITESPACE -> whitespace = true;
                case CASE -> letterCase = true;
                case PUNCTUATION -> punctuation = true;
                case NUMBERING -> numbering = true;
            }
        }
        return new IgnoreOptions(whitespace, letterCase, punctuation, numbering);
    }
}
