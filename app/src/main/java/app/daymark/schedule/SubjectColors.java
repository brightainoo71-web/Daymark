package app.daymark.schedule;

import java.util.Locale;

final class SubjectColors {
    private static final int[] LIGHT = {0xFFAA5B32, 0xFF34766C, 0xFFA25784, 0xFF456AA3,
            0xFF8B6D1D, 0xFF397448, 0xFFA6445E, 0xFF7451A0};
    private static final int[] BRIGHT = {0xFFFFBD85, 0xFF9DDECF, 0xFFEFB5DC, 0xFFC0D3FF,
            0xFFF6D978, 0xFFB3E5A3, 0xFFFFB4BA, 0xFFD9C1FF};

    private SubjectColors() {}

    static int color(String subject, DaymarkTheme.Palette palette, boolean selected) {
        if (subject.isEmpty()) {
            return selected ? palette.lime : palette.leaf;
        }
        int index = Math.floorMod(subject.toLowerCase(Locale.ROOT).hashCode(), LIGHT.length);
        return (selected || palette.dark ? BRIGHT : LIGHT)[index];
    }
}
