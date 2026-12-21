/*
 * Copyright 2026 GhidraKB contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package kb.ui;

import generic.theme.GThemeDefaults;
import generic.theme.Gui;
import kb.model.KbReference;

import javax.swing.UIManager;
import java.awt.Color;
import java.awt.Font;
import java.util.Locale;

/**
 * The Knowledge Base's colors and fonts, derived from the active Ghidra
 * theme so the panel looks native in light and dark themes alike. Colors
 * are read on every call (never cached), so anything painting or
 * rendering with them follows a theme switch on its next repaint.
 *
 * Outside a running Ghidra (unit tests), falls back to Swing's own
 * look-and-feel colors.
 */
public final class KbTheme {

    private KbTheme() {
    }

    public static boolean isDark() {
        try {
            return Gui.isDarkTheme();
        } catch (Throwable t) {
            return luminance(background()) < 0.5;
        }
    }

    /** Background of content areas (the page view, the tree). */
    public static Color background() {
        Color c = ghidraColor(Which.BACKGROUND);
        if (c == null) {
            c = UIManager.getColor("TextArea.background");
        }
        return c != null ? c : Color.WHITE;
    }

    public static Color foreground() {
        Color c = ghidraColor(Which.FOREGROUND);
        if (c == null) {
            c = UIManager.getColor("TextArea.foreground");
        }
        return c != null ? c : Color.BLACK;
    }

    /** Secondary text: bylines, hints, counts. */
    public static Color muted() {
        return blend(foreground(), background(), 0.42);
    }

    /** A faint fill a step away from the background: code, quotes, chips. */
    public static Color subtle() {
        return blend(background(), foreground(), isDark() ? 0.07 : 0.045);
    }

    public static Color border() {
        return blend(background(), foreground(), isDark() ? 0.18 : 0.14);
    }

    public static Color accent() {
        return isDark() ? new Color(0x5B9BFF) : new Color(0x2563EB);
    }

    public static Color error() {
        return isDark() ? new Color(0xF87171) : new Color(0xC62828);
    }

    /** The look-and-feel's regular UI font (what Ghidra's labels use). */
    public static Font uiFont() {
        Font f = UIManager.getFont("Label.font");
        return f != null ? f : new Font(Font.SANS_SERIF, Font.PLAIN, 12);
    }

    private static final String[] MONO_FAMILIES =
            { "JetBrains Mono", "Cascadia Mono", "Consolas", "SF Mono", "Menlo", "DejaVu Sans Mono" };

    /** A modern monospaced font for the editor, at the UI font's size;
     *  falls back to Java's logical Monospaced font. */
    public static Font monoFont() {
        int size = Math.max(12, uiFont().getSize());
        java.util.Set<String> installed = java.util.Set.of(
                java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames());
        for (String family : MONO_FAMILIES) {
            if (installed.contains(family)) {
                return new Font(family, Font.PLAIN, size);
            }
        }
        return new Font(Font.MONOSPACED, Font.PLAIN, size);
    }

    // ----------------------------------------------------------------
    // Tags and link kinds: one stable hue each
    // ----------------------------------------------------------------

    private static final float[] TAG_HUES = { 212, 168, 135, 42, 22, 340, 272, 190, 95, 300 };

    /** The same tag always gets the same hue (String.hashCode is fixed by
     *  the Java spec, so this holds across sessions and machines). */
    static float tagHue(String tag) {
        String key = tag == null ? "" : tag.trim().toLowerCase(Locale.ROOT);
        return TAG_HUES[Math.floorMod(key.hashCode(), TAG_HUES.length)];
    }

    public static Color tagBackground(String tag) {
        return chipBackground(tagHue(tag));
    }

    public static Color tagForeground(String tag) {
        return chipForeground(tagHue(tag));
    }

    private static float linkHue(KbReference.Type type) {
        return switch (type) {
            case FUNCTION -> 212;
            case ADDRESS -> 178;
            case SYMBOL -> 140;
            case DATATYPE -> 272;
            case BOOKMARK -> 28;
            case PAGE -> 44;
        };
    }

    public static Color linkBackground(KbReference.Type type) {
        return chipBackground(linkHue(type));
    }

    public static Color linkForeground(KbReference.Type type) {
        return chipForeground(linkHue(type));
    }

    public static Color brokenBackground() {
        return chipBackground(0);
    }

    public static Color brokenForeground() {
        return chipForeground(0);
    }

    /** A status's dot / bar color; gray for a neutral status. */
    public static Color statusColor(kb.model.PageStatus.Status s) {
        return Float.isNaN(s.hue()) ? blend(muted(), background(), 0.15) : hueStrong(s.hue());
    }

    public static Color statusBackground(kb.model.PageStatus.Status s) {
        return Float.isNaN(s.hue()) ? subtle() : chipBackground(s.hue());
    }

    public static Color statusText(kb.model.PageStatus.Status s) {
        return Float.isNaN(s.hue()) ? foreground() : chipForeground(s.hue());
    }

    /** A soft panel background in this hue (callouts, progress bars). */
    public static Color hueBackground(float hue) {
        return isDark() ? Color.getHSBColor(hue / 360f, 0.35f, 0.22f)
                : Color.getHSBColor(hue / 360f, 0.08f, 0.98f);
    }

    /** A strong color in this hue, readable on {@link #background()}. */
    public static Color hueStrong(float hue) {
        return isDark() ? Color.getHSBColor(hue / 360f, 0.55f, 0.92f)
                : Color.getHSBColor(hue / 360f, 0.85f, 0.70f);
    }

    private static Color chipBackground(float hue) {
        return isDark() ? Color.getHSBColor(hue / 360f, 0.42f, 0.30f)
                : Color.getHSBColor(hue / 360f, 0.14f, 0.96f);
    }

    private static Color chipForeground(float hue) {
        return isDark() ? Color.getHSBColor(hue / 360f, 0.22f, 0.96f)
                : Color.getHSBColor(hue / 360f, 0.80f, 0.42f);
    }

    // ----------------------------------------------------------------
    // Helpers
    // ----------------------------------------------------------------

    /** a mixed with b: t = 0 is a, t = 1 is b. */
    public static Color blend(Color a, Color b, double t) {
        return new Color(
                (int) Math.round(a.getRed() + (b.getRed() - a.getRed()) * t),
                (int) Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * t),
                (int) Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * t));
    }

    /** "#rrggbb", for CSS. */
    public static String hex(Color c) {
        return String.format("#%02x%02x%02x", c.getRed(), c.getGreen(), c.getBlue());
    }

    private static double luminance(Color c) {
        return (0.2126 * c.getRed() + 0.7152 * c.getGreen() + 0.0722 * c.getBlue()) / 255.0;
    }

    private enum Which {
        BACKGROUND, FOREGROUND
    }

    private static Color ghidraColor(Which which) {
        try {
            Color c = which == Which.BACKGROUND ? GThemeDefaults.Colors.BACKGROUND
                    : GThemeDefaults.Colors.FOREGROUND;
            // Resolve to a plain Color: a GColor is only meaningful while
            // a theme is loaded, which isn't the case in unit tests.
            return new Color(c.getRGB());
        } catch (Throwable t) {
            return null;
        }
    }
}
