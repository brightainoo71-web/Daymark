package app.daymark.schedule;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.View;

final class DaymarkTheme {
    static final String DISPLAY_PREFS = "display_preferences";
    static final String APPEARANCE_MODE = "appearance_mode";
    static final String MODE_LIGHT = "light";
    static final String MODE_DARK = "dark";
    static final String MODE_SYSTEM = "system";
    private static final Palette LIGHT = new Palette(false);
    private static final Palette DARK = new Palette(true);

    private DaymarkTheme() {}

    static String appearance(Context context) {
        return context.getSharedPreferences(DISPLAY_PREFS, Context.MODE_PRIVATE)
                .getString(APPEARANCE_MODE, MODE_SYSTEM);
    }

    static void setAppearance(Context context, String mode) {
        context.getSharedPreferences(DISPLAY_PREFS, Context.MODE_PRIVATE)
                .edit().putString(APPEARANCE_MODE, mode).apply();
    }

    static Context contextForAppearance(Context base) {
        String mode = appearance(base);
        int night;
        if (MODE_LIGHT.equals(mode)) {
            night = Configuration.UI_MODE_NIGHT_NO;
        } else if (MODE_DARK.equals(mode)) {
            night = Configuration.UI_MODE_NIGHT_YES;
        } else {
            return base;
        }
        Configuration override = new Configuration();
        override.uiMode = night;
        return base.createConfigurationContext(override);
    }

    static Palette palette(Context context) {
        int night = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return night == Configuration.UI_MODE_NIGHT_YES ? DARK : LIGHT;
    }

    static Typeface body(Context context, int weight) {
        switch (weight) {
            case 500:
                return font(context, R.font.dm_sans_medium, "sans-serif-medium", Typeface.NORMAL);
            case 600:
                return font(context, R.font.dm_sans_semibold, "sans-serif-medium", Typeface.NORMAL);
            case 700:
                return font(context, R.font.dm_sans_bold, "sans-serif", Typeface.BOLD);
            default:
                return font(context, R.font.dm_sans_regular, "sans-serif", Typeface.NORMAL);
        }
    }

    static Typeface display(Context context) {
        return font(context, R.font.fraunces_semibold, "serif", Typeface.BOLD);
    }

    private static Typeface font(Context context, int resource, String family, int style) {
        try {
            return context.getResources().getFont(resource);
        } catch (Resources.NotFoundException unavailable) {
            return Typeface.create(family, style);
        }
    }

    static GradientDrawable surface(Context context, int color, int radius, int stroke) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(context, radius));
        if (stroke != 0) {
            drawable.setStroke(dp(context, 1), stroke);
        }
        return drawable;
    }

    static void clickable(View view, int background, int radius, int stroke, Runnable action) {
        Context context = view.getContext();
        Palette colors = palette(context);
        int ripple = background == colors.green ? 0x33FFFFFF : colors.dark ? 0x26C9E6A0 : 0x2647745C;
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple),
                surface(context, background, radius, stroke), surface(context, Color.WHITE, radius, 0)));
        view.setFocusable(true);
        view.setOnClickListener(ignored -> action.run());
    }

    static int dp(Context context, int value) {
        return Math.round(context.getResources().getDisplayMetrics().density * value);
    }

    static final class Palette {
        final boolean dark;
        final int paper;
        final int surface;
        final int ink;
        final int green;
        final int accent;
        final int leaf;
        final int muted;
        final int mint;
        final int line;
        final int lime = 0xFFC9E6A0;
        final int onGreen;
        final int lightOnGreen;
        final int onLime = 0xFF214737;
        final int outside;
        final int danger;
        final int warning;
        final int past;
        final int nextTime;

        private Palette(boolean dark) {
            this.dark = dark;
            if (dark) {
                paper = 0xFF101713;
                surface = 0xFF18251E;
                ink = 0xFFEFF4EC;
                green = 0xFF346047;
                accent = 0xFFBCE0C4;
                leaf = 0xFF99C5A6;
                muted = 0xFFACBCB0;
                mint = 0xFF293D30;
                line = 0xFF35463B;
                onGreen = 0xFFF5F9F3;
                lightOnGreen = 0xFFDCEBDF;
                outside = 0xFF899B8D;
                danger = 0xFFFFB1A3;
                warning = 0xFF382E21;
                past = 0xFF26332A;
                nextTime = 0xFF2C4F3B;
            } else {
                paper = 0xFFF7F6F0;
                surface = 0xFFFFFFFF;
                ink = 0xFF192F27;
                green = 0xFF214737;
                accent = 0xFF214737;
                leaf = 0xFF47745C;
                muted = 0xFF586B60;
                mint = 0xFFE1EDE2;
                line = 0xFFE2E5DA;
                onGreen = 0xFFFFFFFF;
                lightOnGreen = 0xFFE6EEDD;
                outside = 0xFF68766D;
                danger = 0xFFA34030;
                warning = 0xFFF1EAD8;
                past = 0xFFF0F1E9;
                nextTime = 0xFF345B45;
            }
        }
    }
}
