package ru.chehtk.schedule;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static ru.chehtk.schedule.ScheduleExtractor.Lesson.Kind.LUNCH;
import static ru.chehtk.schedule.ScheduleExtractor.Lesson.Kind.ONLINE;
import static ru.chehtk.schedule.ScheduleExtractor.Lesson.Kind.REGULAR;

public final class ScheduleLessonTest {
    @Test public void detectsOnlineFormatInEitherScheduleColumn() {
        ScheduleExtractor.Lesson markedRoom = new ScheduleExtractor.Lesson(
                "5", "11:25 – 12:10", "Матем.моделирование", "онлайн", false);
        assertEquals(ONLINE, markedRoom.kind);
        assertFalse(markedRoom.hasRoomDetails());
        ScheduleExtractor.Lesson markedSubject = new ScheduleExtractor.Lesson(
                "5", "11:25 – 12:10", "Матем.моделирование (ОН‑ЛАЙН)", "305", false);
        assertEquals(ONLINE, markedSubject.kind);
        assertTrue(markedSubject.hasRoomDetails());
        assertEquals(ONLINE, new ScheduleExtractor.Lesson("2", "", "Лекция дистанционно", "", false).kind);
        ScheduleExtractor.Lesson abbreviatedRoom = new ScheduleExtractor.Lesson(
                "7", "13:20 – 14:05", "Русский язык", "Дист.", false);
        assertEquals(ONLINE, abbreviatedRoom.kind);
        assertFalse(abbreviatedRoom.hasRoomDetails());
    }

    @Test public void separatesLunchFromLessonsAndOtherMergedNotices() {
        assertEquals(LUNCH, new ScheduleExtractor.Lesson("", "12:10 – 12:30", "Обед", "", true).kind);
        assertEquals(REGULAR, new ScheduleExtractor.Lesson("", "", "Завтра занятия онлайн", "", true).kind);
        assertEquals(REGULAR, new ScheduleExtractor.Lesson("1", "", "Онлайн-кассы", "204", false).kind);
        assertEquals(REGULAR, new ScheduleExtractor.Lesson("1", "", "Органическая химия", "", false).kind);
    }
}
