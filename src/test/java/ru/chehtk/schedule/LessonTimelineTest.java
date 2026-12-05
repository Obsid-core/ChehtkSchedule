package ru.chehtk.schedule;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import org.junit.Test;

public final class LessonTimelineTest {
    private static final LocalDate DATE = LocalDate.of(2026, 12, 3);
    private static final ZoneId ZONE = ZoneId.of("Europe/Moscow");

    @Test public void sortsTimedLessonsAndKeepsDocumentNoticesInPlace() {
        ScheduleExtractor.Lesson second = lesson("10:05–11:35");
        ScheduleExtractor.Lesson first = lesson("8:30 – 10:00");
        ScheduleExtractor.Lesson notice = new ScheduleExtractor.Lesson("", "12:00", "Перерыв", "", true);
        ScheduleExtractor.Lesson missingTime = lesson("");
        List<LessonTimeline.Entry> entries = LessonTimeline.sorted(DATE, ZONE,
                Arrays.asList(second, first, notice, missingTime));
        assertSame(first, entries.get(0).lesson);
        assertSame(second, entries.get(1).lesson);
        assertSame(notice, entries.get(2).lesson);
        assertSame(missingTime, entries.get(3).lesson);
    }

    @Test public void startAndEndBoundariesRespectDeviceZoneAndMidnight() {
        ZoneId zone = ZoneId.of("Asia/Yekaterinburg");
        List<LessonTimeline.Entry> entries = LessonTimeline.sorted(DATE, zone,
                Arrays.asList(lesson("23:45 – 00:15")));
        LessonTimeline.Entry night = entries.get(0);
        ZonedDateTime midnight = DATE.plusDays(1).atStartOfDay(zone);
        assertEquals(midnight.minusMinutes(15), night.start);
        assertEquals(midnight.plusMinutes(15), night.end);
        assertEquals(LessonTimeline.State.CURRENT, new LessonTimeline(entries, midnight).state(night, midnight));
        assertEquals(LessonTimeline.State.PAST, new LessonTimeline(entries, night.end).state(night, night.end));
        assertEquals(0, LessonTimeline.minutesUntil(night.end.plusSeconds(5), night.end));
        assertEquals(1, LessonTimeline.minutesUntil(night.end.minusSeconds(1), night.end));
    }

    @Test public void distinguishesCurrentNextAndPastWithoutUsingMergedNotes() {
        List<LessonTimeline.Entry> entries = LessonTimeline.sorted(DATE, ZONE, Arrays.asList(
                lesson("07:00–08:00"), lesson("08:10–09:00"), lesson("09:10–10:00"),
                new ScheduleExtractor.Lesson("", "09:05 – 09:08", "Примечание", "", true)));
        ZonedDateTime now = DATE.atTime(8, 40).atZone(ZONE);
        LessonTimeline timeline = new LessonTimeline(entries, now);
        assertSame(entries.get(1), timeline.current);
        assertSame(entries.get(2), timeline.next);
        assertEquals(LessonTimeline.State.PAST, timeline.state(entries.get(0), now));
        assertEquals(LessonTimeline.State.UNKNOWN, timeline.state(entries.get(3), now));
        assertEquals(20, LessonTimeline.minutesUntil(now, timeline.current.end));
        assertEquals(30, LessonTimeline.minutesUntil(now, timeline.next.start));
    }

    @Test public void usesLatestGroupYearThenAlphabeticalAsBefore() {
        assertEquals("21/2026", LessonTimeline.defaultGroup(Set.of("12/2025", "22/2026", "21/2026")));
        assertNull(LessonTimeline.defaultGroup(Set.of()));
        assertNull(LessonTimeline.startTime(lesson("нет времени")));
    }

    @Test public void movesOnlyFinishedTimedBreaksIntoCompletedLessons() {
        ZonedDateTime end = DATE.atTime(12, 30).atZone(ZONE);
        LessonTimeline.Entry lunch = new LessonTimeline.Entry(DATE, ZONE,
                new ScheduleExtractor.Lesson("", "12:10 – 12:30", "Обед", "", true));
        LessonTimeline.Entry notice = new LessonTimeline.Entry(DATE, ZONE,
                new ScheduleExtractor.Lesson("", "12:10 – 12:30", "Примечание", "", true));
        LessonTimeline.Entry untimed = new LessonTimeline.Entry(DATE, ZONE,
                new ScheduleExtractor.Lesson("", "", "Перерыв", "", true));
        assertFalse(lunch.finishedBreak(end.minusSeconds(1)));
        assertTrue(lunch.finishedBreak(end));
        assertFalse(notice.finishedBreak(end));
        assertFalse(untimed.finishedBreak(end));
    }

    private static ScheduleExtractor.Lesson lesson(String time) {
        return new ScheduleExtractor.Lesson("1", time, "Математика", "307", false);
    }
}
