package ru.chehtk.schedule;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public final class SchedulePaletteTest {
    @Test public void choicesPreserveLegacyIndicesAndIncludeMidnight() {
        String[] labels = Arrays.stream(SchedulePalette.values())
                .map(palette -> palette.label).toArray(String[]::new);
        assertArrayEquals(new String[]{"Шалфей", "Лаванда", "Голубая", "Персик", "AMOLED",
                "Midnight", "Graphite", "Rose", "Amber", "Nord", "Crimson", "Ocean", "Cyber", "Coffee"}, labels);
        assertEquals(SchedulePalette.MIDNIGHT, SchedulePalette.at(SchedulePalette.MIDNIGHT_INDEX));
        assertEquals(SchedulePalette.MIDNIGHT, SchedulePalette.at(-1));
        assertEquals(SchedulePalette.MIDNIGHT, SchedulePalette.at(labels.length));
        assertEquals(0xff0b1020, SchedulePalette.MIDNIGHT.colors(true).background);
        assertEquals(0xff000000, SchedulePalette.AMOLED.colors(true).background);
    }

    @Test public void foregroundsMeetTextContrastInBothThemes() {
        for (SchedulePalette palette : SchedulePalette.values()) {
            for (boolean dark : new boolean[]{true, false}) {
                SchedulePalette.Colors colors = palette.colors(dark);
                for (int background : new int[]{colors.background, colors.surface, colors.soft, colors.tint}) {
                    for (int foreground : new int[]{colors.ink, colors.muted, colors.accent,
                            colors.warning, colors.error}) {
                        assertContrast(palette, foreground, background, 4.5);
                    }
                }
                assertContrast(palette, colors.onAccent, colors.accent, 4.5);
            }
        }
    }

    @Test public void bentoSemanticTextRemainsReadableOnItsActualSurfaces() {
        for (SchedulePalette palette : SchedulePalette.values()) {
            for (boolean dark : new boolean[]{true, false}) {
                SchedulePalette.Colors colors = palette.colors(dark);
                for (int semantic : new int[]{Bento.CREDIT, Bento.EXAM, Bento.LAVENDER, Bento.COMPLETED, Bento.MINT}) {
                    int ink = SchedulePalette.readable(semantic, colors.ink, colors.background, colors.surface, colors.soft);
                    assertContrast(palette, ink, colors.background, 4.5);
                    assertContrast(palette, ink, colors.surface, 4.5);
                    assertContrast(palette, ink, colors.soft, 4.5);
                }
            }
        }
        SchedulePalette.Colors amoled = SchedulePalette.AMOLED.colors(true);
        assertEquals(Bento.SURFACE, amoled.surface);
        assertEquals(Bento.NESTED, amoled.soft);
        assertEquals(Bento.LAVENDER, amoled.accent);
    }

    @Test public void glassForegroundsRemainReadableOverLightAndDarkContent() {
        for (SchedulePalette palette : SchedulePalette.values()) {
            for (boolean dark : new boolean[]{true, false}) {
                SchedulePalette.Colors colors = palette.colors(dark);
                for (int backdrop : new int[]{0xff000000, 0xffffffff}) {
                    int panel = SchedulePalette.mix(backdrop, colors.glassSurface, 128 / 255f);
                    assertContrast(palette, colors.ink, panel, 3);
                    int reflection = SchedulePalette.mix(colors.tint, 0xffffffff, dark ? .07f : .6f);
                    int sheen = SchedulePalette.mix(backdrop, reflection, 237 / 255f);
                    int selectedIcon = SchedulePalette.mix(colors.accent, colors.ink, .24f);
                    assertContrast(palette, colors.ink, sheen, 4.5);
                    assertContrast(palette, selectedIcon, sheen, 3);
                    int capsule = SchedulePalette.mix(backdrop, colors.tint, 216 / 255f);
                    assertContrast(palette, colors.ink, capsule, 4.5);
                    assertContrast(palette, selectedIcon, capsule, 3);
                    int capsuleEdge = SchedulePalette.mix(backdrop,
                            SchedulePalette.mix(colors.tint, colors.accent, .10f), 231 / 255f);
                    assertContrast(palette, colors.ink, capsuleEdge, 4.5);
                    assertContrast(palette, selectedIcon, capsuleEdge, 3);
                }
            }
        }
    }

    @Test public void onlineAndLunchCardsStayDistinctAndReadableInEveryPalette() {
        for (SchedulePalette palette : SchedulePalette.values()) {
            for (boolean dark : new boolean[]{true, false}) {
                SchedulePalette.Colors colors = palette.colors(dark);
                assertNotEquals(colors.onlineLesson.surface, colors.lunch.surface);
                for (SchedulePalette.LessonColors lesson : new SchedulePalette.LessonColors[]{
                        colors.onlineLesson, colors.lunch}) {
                    for (int fill : new int[]{lesson.surface, lesson.highlight}) {
                        assertNotEquals(colors.surface, fill);
                        assertContrast(palette, colors.ink, fill, 4.5);
                        assertContrast(palette, lesson.accent, fill, 4.5);
                        assertContrast(palette, lesson.muted, fill, 4.5);
                    }
                    assertContrast(palette, lesson.accent, colors.background, 3);
                }
            }
        }
    }

    private static void assertContrast(SchedulePalette palette, int foreground, int background, double expected) {
        double actual = SchedulePalette.contrast(foreground, background);
        assertTrue(palette.label + " " + Integer.toHexString(foreground) + " on "
                + Integer.toHexString(background) + " contrast " + actual, actual >= expected);
    }
}
