package ru.chehtk.schedule;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.util.Log;

import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

public final class ScheduleBackground {
    static final int NOTIFICATION_PERMISSION_REQUEST = 120;
    static final String ARCHIVE_UPDATED = "ru.chehtk.schedule.ARCHIVE_UPDATED";
    static final String INTERNAL_ARCHIVE_UPDATE = "ru.chehtk.schedule.INTERNAL_ARCHIVE_UPDATE";
    static final String LESSONS = "lessons";
    private static final String CHANGES = "schedule_changes";
    private static final String TAG = "ScheduleBackground";
    private static final int REFRESH_JOB = 12000;
    private static final int REMINDER_JOB = 12001;
    private static final int CHANGES_NOTIFICATION = 1;
    private static final String WIFI_ONLY = "wifi_only";
    private static final DateTimeFormatter CHANGE_DATE = DateTimeFormatter.ofPattern(
            "d MMMM", Locale.forLanguageTag("ru-RU"));

    private ScheduleBackground() {}

    static void configure(Context context) {
        createChannels(context);
        AppSettings settings = new AppSettings(context);
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        if (settings.background()) {
            long interval = TimeUnit.MINUTES.toMillis(settings.refreshMinutes());
            boolean wifiOnly = settings.wifiOnly();
            JobInfo previous = scheduler.getPendingJob(REFRESH_JOB);
            if (previous == null || previous.getIntervalMillis() != interval
                    || previous.getExtras().getBoolean(WIFI_ONLY) != wifiOnly) {
                PersistableBundle extras = new PersistableBundle();
                extras.putBoolean(WIFI_ONLY, wifiOnly);
                JobInfo.Builder job = job(context, REFRESH_JOB)
                        .setPeriodic(interval, JobInfo.getMinFlexMillis()).setPersisted(true)
                        .setRequiresBatteryNotLow(true).setExtras(extras);
                if (wifiOnly && Build.VERSION.SDK_INT >= 28) {
                    job.setRequiredNetwork(new NetworkRequest.Builder()
                            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build());
                } else {
                    // The runtime transport check also applies on API 26 and 27.
                    job.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY);
                }
                if (scheduler.schedule(job.build()) != JobScheduler.RESULT_SUCCESS) {
                    Log.w(TAG, "Unable to schedule the periodic refresh");
                }
            }
        } else {
            scheduler.cancel(REFRESH_JOB);
        }
        if (!settings.notifyChanges()) {
            context.getSystemService(NotificationManager.class).cancel(CHANGES, CHANGES_NOTIFICATION);
        }
        if (!settings.notifyLessons() || !notificationsAllowed(context, LESSONS)) {
            scheduler.cancel(REMINDER_JOB);
            ScheduleReminders.cancel(context);
        }
    }

    static String networkProblem(Context context) {
        return networkProblem(context, true);
    }

    static boolean mayUseNetwork(Context context) {
        return networkProblem(context, false) == null;
    }

    static ScheduleRepository.Update refresh(Context context, ScheduleRepository repository,
                                             Consumer<String> progress, BooleanSupplier allowed) throws IOException {
        return refresh(context, repository, progress, days -> {}, allowed, false);
    }

    static ScheduleRepository.Update refresh(Context context, ScheduleRepository repository, Consumer<String> progress,
                                             Consumer<List<ScheduleRepository.Day>> archiveChanged,
                                             BooleanSupplier allowed, boolean restoreDeleted) throws IOException {
        AppSettings settings = new AppSettings(context);
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        boolean wifiOnly = settings.wifiOnly();
        Network wifi = wifiOnly ? manager.getActiveNetwork() : null;
        return repository.refresh(progress, archiveChanged,
                () -> allowed.getAsBoolean() && settings.wifiOnly() == wifiOnly
                        && (!wifiOnly || (wifi != null && wifi.equals(manager.getActiveNetwork())))
                        && mayUseNetwork(context), wifi, restoreDeleted);
    }

    private static String networkProblem(Context context, boolean checkValidation) {
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        Network active = manager.getActiveNetwork();
        NetworkCapabilities capabilities = active == null ? null : manager.getNetworkCapabilities(active);
        if (capabilities == null || !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            return "Нет подключения к интернету.";
        }
        if (new AppSettings(context).wifiOnly()
                && !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            return "Для обновления подключитесь к Wi‑Fi.";
        }
        if (checkValidation && !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
            return "Доступ в интернет не подтверждён.";
        }
        return null;
    }

    static void requestPermission(Activity activity) {
        createChannels(activity);
        if (Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    NOTIFICATION_PERMISSION_REQUEST);
        }
    }

    static void onRefresh(Context context, ScheduleRepository.Update update) {
        if (!update.changedDates.isEmpty() && new AppSettings(context).notifyChanges()) {
            List<LocalDate> dates = new ArrayList<>(update.changedDates);
            Collections.sort(dates);
            List<String> visible = new ArrayList<>();
            for (int i = 0; i < Math.min(3, dates.size()); i++) visible.add(CHANGE_DATE.format(dates.get(i)));
            String message = String.join(", ", visible);
            if (dates.size() > visible.size()) message += " и ещё " + (dates.size() - visible.size());
            post(context, CHANGES, CHANGES, CHANGES_NOTIFICATION, "Расписание обновилось", message);
        }
        queueReminderRebuild(context);
    }

    static void rebuildReminders(Context context) {
        ScheduleReminders.rebuild(context);
    }

    static void queueReminderRebuild(Context context) {
        if (new AppSettings(context).notifyLessons() && notificationsAllowed(context, LESSONS)) {
            JobScheduler scheduler = context.getSystemService(JobScheduler.class);
            scheduler.schedule(job(context, REMINDER_JOB).setOverrideDeadline(0).build());
        }
    }

    private static JobInfo.Builder job(Context context, int id) {
        return new JobInfo.Builder(id, new ComponentName(context, Jobs.class));
    }

    private static void createChannels(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANGES, "Изменения расписания",
                NotificationManager.IMPORTANCE_DEFAULT));
        manager.createNotificationChannel(new NotificationChannel(LESSONS, "Напоминания о занятиях",
                NotificationManager.IMPORTANCE_DEFAULT));
    }

    static boolean notificationsAllowed(Context context, String channel) {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return false;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        NotificationChannel found = manager.getNotificationChannel(channel);
        return manager.areNotificationsEnabled()
                && (found == null || found.getImportance() != NotificationManager.IMPORTANCE_NONE);
    }

    static boolean post(Context context, String channel, String tag, int id, String title, String detail) {
        createChannels(context);
        if (!notificationsAllowed(context, channel)) return false;
        Intent open = new Intent(context, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent action = PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(detail)
                .setStyle(new Notification.BigTextStyle().bigText(detail))
                .setContentIntent(action)
                .setAutoCancel(true)
                .build();
        try {
            context.getSystemService(NotificationManager.class).notify(tag, id, notification);
            return true;
        } catch (SecurityException denied) {
            // Permission may have been withdrawn after the eligibility check.
            return false;
        }
    }

    public static final class Jobs extends JobService {
        private final Handler main = new Handler(Looper.getMainLooper());
        private final ExecutorService worker = Executors.newSingleThreadExecutor();
        private final Map<Integer, JobRun> running = new HashMap<>();

        @Override public boolean onStartJob(JobParameters parameters) {
            int id = parameters.getJobId();
            JobRun previous = running.remove(id);
            if (previous != null) previous.task.cancel(true);
            JobRun run = new JobRun();
            running.put(id, run);
            run.task = worker.submit(() -> {
                try {
                    if (id == REFRESH_JOB && mayRefresh()) {
                        ScheduleRepository.Update update = refresh(this, new ScheduleRepository(this),
                                ignored -> {}, this::backgroundEnabled);
                        sendBroadcast(new Intent(ARCHIVE_UPDATED).setPackage(getPackageName()),
                                INTERNAL_ARCHIVE_UPDATE);
                        if (backgroundEnabled()) onRefresh(this, update);
                    } else if (id == REMINDER_JOB) {
                        rebuildReminders(this);
                    }
                } catch (IOException | RuntimeException failure) {
                    if (!Thread.currentThread().isInterrupted()) Log.w(TAG, "Scheduled job failed", failure);
                } finally {
                    main.post(() -> {
                        if (running.remove(id, run)) jobFinished(parameters, false);
                    });
                }
            });
            return true;
        }

        private boolean mayRefresh() {
            return backgroundEnabled() && mayUseNetwork(this);
        }

        private boolean backgroundEnabled() {
            return !Thread.currentThread().isInterrupted() && new AppSettings(this).background();
        }

        @Override public boolean onStopJob(JobParameters parameters) {
            JobRun run = running.remove(parameters.getJobId());
            if (run != null) run.task.cancel(true);
            AppSettings settings = new AppSettings(this);
            return parameters.getJobId() == REFRESH_JOB ? settings.background() : settings.notifyLessons();
        }

        @Override public void onDestroy() {
            running.clear();
            worker.shutdownNow();
            super.onDestroy();
        }

        private static final class JobRun {
            Future<?> task;
        }
    }
}
