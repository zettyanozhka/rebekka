package org.telegram.messenger.rebekka.color;

import org.telegram.messenger.rebekka.color.hct.Hct;
import org.telegram.messenger.rebekka.color.palettes.TonalPalette;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/** Pure-Java, testable Material 3 Tonal Spot 2021 roles at normal contrast. */
public final class RebekkaMaterialPalette {
    private RebekkaMaterialPalette() { }

    public static Map<String, Integer> createRoles(int seed, boolean dark) {
        double hue = Hct.fromInt(seed | 0xff000000).getHue();
        TonalPalette primary = TonalPalette.fromHueAndChroma(hue, 36);
        TonalPalette secondary = TonalPalette.fromHueAndChroma(hue, 16);
        TonalPalette tertiary = TonalPalette.fromHueAndChroma((hue + 60) % 360, 24);
        TonalPalette neutral = TonalPalette.fromHueAndChroma(hue, 6);
        TonalPalette variant = TonalPalette.fromHueAndChroma(hue, 8);
        TonalPalette error = TonalPalette.fromHueAndChroma(25, 84);
        Map<String, Integer> roles = new HashMap<>();
        roles.put("surface", neutral.tone(dark ? 6 : 98));
        roles.put("surfaceContainerLowest", neutral.tone(dark ? 4 : 100));
        roles.put("surfaceContainerLow", neutral.tone(dark ? 10 : 96));
        roles.put("surfaceContainer", neutral.tone(dark ? 12 : 94));
        roles.put("surfaceContainerHigh", neutral.tone(dark ? 17 : 92));
        roles.put("surfaceContainerHighest", neutral.tone(dark ? 22 : 90));
        roles.put("onSurface", neutral.tone(dark ? 90 : 10));
        roles.put("onSurfaceVariant", variant.tone(dark ? 80 : 30));
        roles.put("outline", variant.tone(dark ? 60 : 50));
        roles.put("outlineVariant", variant.tone(dark ? 30 : 80));
        roles.put("primary", primary.tone(dark ? 80 : 40));
        roles.put("onPrimary", primary.tone(dark ? 20 : 100));
        roles.put("primaryContainer", primary.tone(dark ? 30 : 90));
        roles.put("onPrimaryContainer", primary.tone(dark ? 90 : 30));
        roles.put("secondary", secondary.tone(dark ? 80 : 40));
        roles.put("onSecondary", secondary.tone(dark ? 20 : 100));
        roles.put("secondaryContainer", secondary.tone(dark ? 30 : 90));
        roles.put("onSecondaryContainer", secondary.tone(dark ? 90 : 30));
        roles.put("tertiary", tertiary.tone(dark ? 80 : 40));
        roles.put("tertiaryContainer", tertiary.tone(dark ? 30 : 90));
        roles.put("error", error.tone(dark ? 80 : 40));
        roles.put("onError", error.tone(dark ? 20 : 100));
        roles.put("errorContainer", error.tone(dark ? 30 : 90));
        roles.put("onErrorContainer", error.tone(dark ? 90 : 30));
        return Collections.unmodifiableMap(roles);
    }
}
