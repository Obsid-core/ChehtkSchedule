package ru.chehtk.schedule;

enum SchedulePalette {
    SAGE("Шалфей", false, 0xfff1f4ef, 0xffffffff, 0xff6d8b74),
    LAVENDER("Лаванда", false, 0xfff5f1fa, 0xffffffff, 0xff8b79a8),
    BLUE("Голубая", false, 0xffeff7fc, 0xffffffff, 0xff4d8fb8),
    PEACH("Персик", false, 0xfffff3ed, 0xffffffff, 0xffd98263),
    AMOLED("AMOLED", true, Bento.BACKGROUND, Bento.SURFACE, Bento.LAVENDER),
    MIDNIGHT("Midnight", true, 0xff0b1020, 0xff151c31, 0xff8ea7ff),
    GRAPHITE("Graphite", true, 0xff111315, 0xff1d2124, 0xffaeb8c2),
    ROSE("Rose", true, 0xff24151d, 0xff34202b, 0xfff3a6c0),
    AMBER("Amber", true, 0xff21180b, 0xff30230e, 0xfff2b84b),
    NORD("Nord", true, 0xff2e3440, 0xff3b4252, 0xff88c0d0),
    CRIMSON("Crimson", true, 0xff210f14, 0xff32151d, 0xfff06a83),
    OCEAN("Ocean", true, 0xff071b24, 0xff0d2a36, 0xff43c6c8),
    CYBER("Cyber", true, 0xff080a14, 0xff12162a, 0xffb8ff3d),
    COFFEE("Coffee", true, 0xff1e1511, 0xff2b1e18, 0xffd7a77b);

    static final int AMOLED_INDEX = AMOLED.ordinal();
    static final int MIDNIGHT_INDEX = MIDNIGHT.ordinal();
    private static final SchedulePalette[] ALL = values();

    final String label;
    final boolean nativeDark;
    final int background;
    final int surface;
    final int accent;

    SchedulePalette(String label, boolean nativeDark, int background, int surface, int accent) {
        this.label = label;
        this.nativeDark = nativeDark;
        this.background = background;
        this.surface = surface;
        this.accent = accent;
    }

    static SchedulePalette at(int index) {
        return index >= 0 && index < ALL.length ? ALL[index] : MIDNIGHT;
    }

    Colors colors(boolean dark) {
        if (this == AMOLED && dark) {
            return new Colors(Bento.BACKGROUND, Bento.SURFACE, Bento.NESTED, Bento.DIVIDER,
                    Bento.INK, Bento.MUTED, Bento.LAVENDER, Bento.BACKGROUND, Bento.PRESSED,
                    Bento.CREDIT, Bento.ERROR, Bento.SURFACE,
                    new LessonColors(0xff342649, Bento.LAVENDER, Bento.INK),
                    new LessonColors(0xff293a30, Bento.MINT, Bento.INK));
        }
        int base = dark ? 0xff11131a : 0xffffffff;
        int background = nativeDark == dark ? this.background : mix(base, accent, dark ? .12f : .07f);
        int surface = nativeDark == dark ? this.surface : mix(base, accent, dark ? .17f : .025f);
        int ink = dark ? 0xfff5f3f5 : 0xff18202e;
        int soft = mix(surface, accent, .07f);
        int tint = mix(surface, accent, dark ? .13f : .14f);
        int foreground = readable(accent, ink, background, surface, soft, tint);
        int muted = readable(mix(ink, surface, .27f), ink, background, surface, soft, tint);
        int warning = readable(dark ? 0xffffd6aa : 0xff7d4a2d, ink, background, surface, soft, tint);
        int error = readable(dark ? 0xffffb7c3 : 0xff9a2544, ink, background, surface, soft, tint);
        int accentGround = dark ? background : 0xffffffff;
        int onAccent = contrast(foreground, accentGround) >= 4.5 ? accentGround : ink;
        int glassSurface = dark ? mix(surface, 0xff000000, .65f) : surface;
        LessonColors onlineLesson = new LessonColors(dark ? 0xff342649 : 0xfff0e7fb,
                dark ? 0xffc7a8f5 : 0xff63458f, ink);
        LessonColors lunch = new LessonColors(dark ? 0xff293a30 : 0xffe6eee4,
                dark ? 0xffaccbb1 : 0xff3f634a, ink);
        return new Colors(background, surface, soft, mix(surface, ink, dark ? .17f : .15f),
                ink, muted, foreground, onAccent, tint, warning, error, glassSurface, onlineLesson, lunch);
    }

    static int readable(int preferred, int ink, int... backgrounds) {
        for (int step = 0; step < 20; step++) {
            int color = mix(preferred, ink, step / 20f);
            boolean readable = true;
            for (int background : backgrounds) {
                if (contrast(color, background) < 4.5) {
                    readable = false;
                    break;
                }
            }
            if (readable) return color;
        }
        return ink;
    }

    static int mix(int first, int second, float ratio) {
        int red = blendChannel(first >>> 16, second >>> 16, ratio);
        int green = blendChannel(first >>> 8, second >>> 8, ratio);
        int blue = blendChannel(first, second, ratio);
        return 0xff000000 | red << 16 | green << 8 | blue;
    }

    private static int blendChannel(int first, int second, float ratio) {
        return Math.round((first & 255) * (1 - ratio) + (second & 255) * ratio);
    }

    static double contrast(int first, int second) {
        double lighter = luminance(first);
        double darker = luminance(second);
        return (Math.max(lighter, darker) + .05) / (Math.min(lighter, darker) + .05);
    }

    private static double luminance(int color) {
        return .2126 * linear(color >>> 16) + .7152 * linear(color >>> 8) + .0722 * linear(color);
    }

    private static double linear(int channel) {
        double value = (channel & 255) / 255.0;
        return value <= .04045 ? value / 12.92 : Math.pow((value + .055) / 1.055, 2.4);
    }

    static final class LessonColors {
        final int surface, highlight, accent, muted;

        LessonColors(int surface, int accent, int ink) {
            this.surface = surface;
            highlight = mix(surface, accent, .10f);
            this.accent = readable(accent, ink, surface, highlight);
            muted = readable(mix(ink, surface, .27f), ink, surface, highlight);
        }
    }

    static final class Colors {
        final int background, surface, soft, stroke, ink, muted, accent, onAccent, tint, warning, error,
                glassSurface;
        final LessonColors onlineLesson, lunch;

        Colors(int background, int surface, int soft, int stroke, int ink, int muted, int accent,
               int onAccent, int tint, int warning, int error, int glassSurface,
               LessonColors onlineLesson, LessonColors lunch) {
            this.background = background;
            this.surface = surface;
            this.soft = soft;
            this.stroke = stroke;
            this.ink = ink;
            this.muted = muted;
            this.accent = accent;
            this.onAccent = onAccent;
            this.tint = tint;
            this.warning = warning;
            this.error = error;
            this.glassSurface = glassSurface;
            this.onlineLesson = onlineLesson;
            this.lunch = lunch;
        }
    }
}
