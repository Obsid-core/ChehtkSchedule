package ru.chehtk.schedule;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class LessonTimeline {
    private static final Pattern TIME = Pattern.compile("(?<![0-9])([01]?[0-9]|2[0-3])[:.,]([0-5][0-9])(?![0-9])");

    enum State { PAST, CURRENT, NEXT, UPCOMING, UNKNOWN }

    static final class Entry {
        final ScheduleExtractor.Lesson lesson;
        final ZonedDateTime start;
        final ZonedDateTime end;

        Entry(LocalDate date, ZoneId zone, ScheduleExtractor.Lesson lesson) {
            this.lesson = lesson;
            Matcher times = TIME.matcher(lesson.time);
            LocalTime first = times.find() ? asTime(times) : null;
            LocalTime last = first != null && times.find() ? asTime(times) : null;
            start = first == null ? null : date.atTime(first).atZone(zone);
            end = last == null ? null : date.plusDays(last.isBefore(first) ? 1 : 0).atTime(last).atZone(zone);
        }

        boolean current(ZonedDateTime now) {
            return start != null && end != null && !now.isBefore(start) && now.isBefore(end);
        }

        boolean finishedBreak(ZonedDateTime now) {
            boolean isBreak = lesson.kind == ScheduleExtractor.Lesson.Kind.LUNCH
                    || (lesson.merged && lesson.subject.regionMatches(true, 0, "Перерыв", 0, 7));
            return isBreak && start != null && end != null && end.isAfter(start)
                    && !now.isBefore(end);
        }
    }

    final List<Entry> entries;
    final Entry current;
    final Entry next;

    LessonTimeline(List<Entry> entries, ZonedDateTime now) {
        this.entries = entries;
        Entry active = null;
        Entry upcoming = null;
        for (Entry entry : entries) {
            if (entry.lesson.merged || entry.start == null) continue;
            if (active == null && entry.current(now)) active = entry;
            if (now.isBefore(entry.start) && (upcoming == null || entry.start.isBefore(upcoming.start))) {
                upcoming = entry;
            }
        }
        current = active;
        next = upcoming;
    }

    static List<Entry> sorted(LocalDate date, ZoneId zone, List<ScheduleExtractor.Lesson> lessons) {
        List<Entry> entries = new ArrayList<>();
        for (ScheduleExtractor.Lesson lesson : lessons) entries.add(new Entry(date, zone, lesson));
        // Keep document-wide notices anchored in the original sequence.
        Comparator<Entry> order = Comparator.comparing(entry -> entry.start,
                Comparator.nullsLast(Comparator.naturalOrder()));
        int first = 0;
        for (int i = 0; i <= entries.size(); i++) {
            if (i == entries.size() || entries.get(i).lesson.merged) {
                entries.subList(first, i).sort(order);
                first = i + 1;
            }
        }
        return entries;
    }

    State state(Entry entry, ZonedDateTime now) {
        if (entry.lesson.merged || entry.start == null) return State.UNKNOWN;
        if (entry.current(now)) return State.CURRENT;
        if (entry == next) return State.NEXT;
        if (now.isBefore(entry.start)) return State.UPCOMING;
        if (entry.end != null || now.toLocalDate().isAfter(entry.start.toLocalDate())) return State.PAST;
        return State.UNKNOWN;
    }

    static long minutesUntil(ZonedDateTime now, ZonedDateTime target) {
        Duration remaining = Duration.between(now, target);
        if (remaining.compareTo(Duration.ZERO) <= 0) return 0;
        long wholeMinutes = remaining.toMinutes();
        return remaining.equals(Duration.ofMinutes(wholeMinutes)) ? wholeMinutes : wholeMinutes + 1;
    }

    static LocalTime startTime(ScheduleExtractor.Lesson lesson) {
        Matcher times = TIME.matcher(lesson.time);
        return times.find() ? asTime(times) : null;
    }

    static ZonedDateTime startsAt(LocalDate date, ScheduleExtractor.Lesson lesson, ZoneId zone) {
        LocalTime time = startTime(lesson);
        return time == null ? null : date.atTime(time).atZone(zone);
    }

    private static LocalTime asTime(Matcher matcher) {
        return LocalTime.of(Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2)));
    }

    static String defaultGroup(Set<String> groups) {
        return groups.stream().min(Comparator.comparingInt(LessonTimeline::groupYear).reversed()
                .thenComparing(Comparator.naturalOrder())).orElse(null);
    }

    private static int groupYear(String group) {
        int slash = group.lastIndexOf('/');
        if (slash < 0 || group.length() - slash != 5) return -1;
        try {
            return Integer.parseInt(group.substring(slash + 1));
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }
}
