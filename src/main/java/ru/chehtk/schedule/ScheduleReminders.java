package ru.chehtk.schedule;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Log;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class ScheduleReminders {
    private static final String TAG = "ScheduleReminders";
    private static final String LESSON = "ru.chehtk.schedule.REMIND_LESSON";
    private static final String ROLLOVER = "ru.chehtk.schedule.ROLL_REMINDERS";
    private static final String PENDING = "pending";
    private static final String DELIVERED = "delivered";
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);
    private static final Object LOCK = new Object();
    private static final Map<String, ScheduleExtractor.Result> PARSED = new LinkedHashMap<>();
    private static long revision;

    private ScheduleReminders() {}

    static void rebuild(Context context) {
        AppSettings settings = new AppSettings(context);
        if (!enabled(context, settings) || Thread.currentThread().isInterrupted()) return;
        String group = settings.group();
        int minutes = settings.reminderMinutes();
        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = LocalDate.now(zone);
        long request;
        synchronized (LOCK) {
            request = ++revision;
            scheduleRollover(context, today, zone);
        }
        Map<String, Reminder> reminders;
        try {
            reminders = collect(context, zone, today, group);
        } catch (IOException failure) {
            if (!Thread.currentThread().isInterrupted()) Log.w(TAG, "Unable to prepare lesson reminders", failure);
            return;
        }
        synchronized (LOCK) {
            if (request != revision || Thread.currentThread().isInterrupted()
                    || !enabled(context, settings) || !ZoneId.systemDefault().equals(zone)
                    || !Objects.equals(group, settings.group()) || minutes != settings.reminderMinutes()) return;
            replaceAlarms(context, reminders, minutes, zone, today);
        }
    }

    static void cancel(Context context) {
        synchronized (LOCK) {
            revision++;
            SharedPreferences state = state(context);
            AlarmManager alarms = context.getSystemService(AlarmManager.class);
            for (String id : state.getStringSet(PENDING, Collections.emptySet())) {
                cancelAlarm(context, alarms, new Intent(LESSON).setData(Uri.parse(id)));
            }
            cancelAlarm(context, alarms, new Intent(ROLLOVER));
            state.edit().remove(PENDING).apply();
        }
    }

    private static Map<String, Reminder> collect(Context context, ZoneId zone, LocalDate today,
                                                String preferredGroup) throws IOException {
        List<ScheduleRepository.Day> days = new ScheduleRepository(context).load();
        ScheduleExtractor extractor = new ScheduleExtractor(context);
        Map<String, Reminder> result = new LinkedHashMap<>();
        Instant now = Instant.now();
        for (ScheduleRepository.Day day : days) {
            if (Thread.currentThread().isInterrupted()) break;
            if (day.date.isBefore(today) || day.date.isAfter(today.plusDays(1))) continue;
            ScheduleExtractor.Result parsed;
            try {
                parsed = parse(extractor, day);
            } catch (InterruptedIOException cancelled) {
                throw cancelled;
            } catch (IOException | RuntimeException | LinkageError failure) {
                Log.w(TAG, "Unable to read the schedule for " + day.date, failure);
                continue;
            }
            String group = preferredGroup == null ? LessonTimeline.defaultGroup(parsed.groups.keySet()) : preferredGroup;
            List<ScheduleExtractor.Lesson> lessons = parsed.groups.get(group);
            if (lessons == null) continue;
            for (ScheduleExtractor.Lesson lesson : lessons) {
                if (lesson.merged) continue;
                ZonedDateTime starts = LessonTimeline.startsAt(day.date, lesson, zone);
                if (starts == null || !starts.toInstant().isAfter(now)) continue;
                String id = new Uri.Builder().scheme("schedule-reminder").authority("lesson")
                        .appendPath(day.date.toString()).appendPath(group)
                        .appendPath(CLOCK.format(starts)).build().toString();
                Reminder reminder = result.computeIfAbsent(id, unused -> new Reminder(starts, group));
                String detail = lesson.subject + (lesson.room.isEmpty() ? "" : " · каб. " + lesson.room);
                if (!reminder.lessons.contains(detail)) reminder.lessons.add(detail);
            }
        }
        return result;
    }

    private static ScheduleExtractor.Result parse(ScheduleExtractor extractor, ScheduleRepository.Day day)
            throws IOException {
        String key = day.date + ":" + day.pdfRevision + ":" + day.pngRevision + ":" + day.preferPng;
        synchronized (LOCK) {
            ScheduleExtractor.Result cached = PARSED.get(key);
            if (cached != null) return cached;
        }
        ScheduleExtractor.Result result = extractor.extract(day.pdf, day.png, day.preferPng);
        synchronized (LOCK) {
            PARSED.put(key, result);
            if (PARSED.size() > 4) PARSED.remove(PARSED.keySet().iterator().next());
        }
        return result;
    }

    private static void replaceAlarms(Context context, Map<String, Reminder> reminders, int minutes,
                                      ZoneId zone, LocalDate today) {
        SharedPreferences state = state(context);
        Set<String> scheduled = new HashSet<>();
        String oldest = today.minusDays(1).toString();
        Set<String> delivered = new HashSet<>(state.getStringSet(DELIVERED, Collections.emptySet()));
        delivered.removeIf(id -> {
            List<String> key = Uri.parse(id).getPathSegments();
            return key.isEmpty() || key.get(0).compareTo(oldest) < 0;
        });
        AlarmManager alarms = context.getSystemService(AlarmManager.class);
        long now = System.currentTimeMillis();
        for (Map.Entry<String, Reminder> item : reminders.entrySet()) {
            String id = item.getKey();
            Reminder reminder = item.getValue();
            long start = reminder.starts.toInstant().toEpochMilli();
            if (start <= now || delivered.contains(id)) continue;
            long target = reminder.starts.minusMinutes(minutes).toInstant().toEpochMilli();
            Intent intent = new Intent(LESSON).setData(Uri.parse(id))
                    .putExtra("start", start)
                    .putExtra("minutes", minutes)
                    .putExtra("group", reminder.group)
                    .putExtra("zone", zone.getId())
                    .putExtra("detail", String.join("\n", reminder.lessons))
                    .putExtra("time", CLOCK.format(reminder.starts));
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, Math.max(now, target),
                    operation(context, intent, PendingIntent.FLAG_UPDATE_CURRENT));
            scheduled.add(id);
        }
        for (String old : state.getStringSet(PENDING, Collections.emptySet())) {
            if (!scheduled.contains(old)) cancelAlarm(context, alarms, new Intent(LESSON).setData(Uri.parse(old)));
        }
        state.edit().putStringSet(PENDING, scheduled).putStringSet(DELIVERED, delivered).apply();
    }

    private static void scheduleRollover(Context context, LocalDate today, ZoneId zone) {
        long midnight = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        context.getSystemService(AlarmManager.class).set(AlarmManager.RTC, midnight,
                operation(context, new Intent(ROLLOVER), PendingIntent.FLAG_UPDATE_CURRENT));
    }

    private static void cancelAlarm(Context context, AlarmManager alarms, Intent intent) {
        PendingIntent operation = operation(context, intent, PendingIntent.FLAG_NO_CREATE);
        if (operation != null) {
            alarms.cancel(operation);
            operation.cancel();
        }
    }

    private static PendingIntent operation(Context context, Intent intent, int flags) {
        return PendingIntent.getBroadcast(context, 0, intent.setClass(context, Receiver.class),
                PendingIntent.FLAG_IMMUTABLE | flags);
    }

    private static SharedPreferences state(Context context) {
        return context.getSharedPreferences("schedule_reminders", Context.MODE_PRIVATE);
    }

    private static boolean enabled(Context context, AppSettings settings) {
        return settings.notifyLessons() && ScheduleBackground.notificationsAllowed(context, ScheduleBackground.LESSONS);
    }

    private static void deliver(Context context, Intent intent) {
        String id = intent.getDataString();
        if (id == null) return;
        synchronized (LOCK) {
            SharedPreferences state = state(context);
            Set<String> scheduled = new HashSet<>(state.getStringSet(PENDING, Collections.emptySet()));
            if (!scheduled.remove(id)) return;
            Set<String> delivered = new HashSet<>(state.getStringSet(DELIVERED, Collections.emptySet()));
            AppSettings settings = new AppSettings(context);
            String group = settings.group();
            if (enabled(context, settings) && !delivered.contains(id)
                    && (group == null || group.equals(intent.getStringExtra("group")))
                    && settings.reminderMinutes() == intent.getIntExtra("minutes", 0)
                    && ZoneId.systemDefault().getId().equals(intent.getStringExtra("zone"))
                    && System.currentTimeMillis() < intent.getLongExtra("start", 0)
                    && ScheduleBackground.post(context, ScheduleBackground.LESSONS, id, 1,
                            "Занятие в " + intent.getStringExtra("time"), intent.getStringExtra("detail"))) {
                delivered.add(id);
            }
            state.edit().putStringSet(PENDING, scheduled).putStringSet(DELIVERED, delivered).apply();
        }
    }

    private static final class Reminder {
        final ZonedDateTime starts;
        final String group;
        final List<String> lessons = new ArrayList<>();

        Reminder(ZonedDateTime starts, String group) {
            this.starts = starts;
            this.group = group;
        }
    }

    public static final class Receiver extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (LESSON.equals(action)) {
                deliver(context, intent);
            } else if (ROLLOVER.equals(action)) {
                ScheduleBackground.queueReminderRebuild(context);
            } else if (Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                    || Intent.ACTION_TIME_CHANGED.equals(action) || Intent.ACTION_TIMEZONE_CHANGED.equals(action)) {
                cancel(context);
                ScheduleBackground.configure(context);
                ScheduleBackground.queueReminderRebuild(context);
            }
        }
    }
}
