package ru.chehtk.schedule;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.BroadcastReceiver;
import android.content.ActivityNotFoundException;
import android.net.ConnectivityManager;
import android.net.Network;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.EditText;
import android.widget.Switch;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.InputMethodManager;
import android.transition.ChangeBounds;
import android.transition.TransitionManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.io.IOException;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.IntConsumer;
import android.text.format.Formatter;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static ru.chehtk.schedule.ScheduleUi.Icon;
import static ru.chehtk.schedule.ScheduleUi.Motion;
import static ru.chehtk.schedule.AppSettings.NumberOption;
import static ru.chehtk.schedule.AppSettings.Toggle;

public final class MainActivity extends Activity {
    private static final int SCHEDULE = 0, ARCHIVE = 1, SETTINGS = 2;
    private static final Locale RUSSIAN = Locale.forLanguageTag("ru-RU");
    private static final ZoneId COLLEGE_ZONE = ZoneId.of("Europe/Moscow");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMMM", RUSSIAN);
    private static final DateTimeFormatter FULL_DATE = DateTimeFormatter.ofPattern("d MMMM yyyy", RUSSIAN);
    private static final DateTimeFormatter NUMERIC_DATE = DateTimeFormatter.ofPattern("dd.MM.uuuu", RUSSIAN);
    private static final DateTimeFormatter WEEKDAY = DateTimeFormatter.ofPattern("EEEE", RUSSIAN);
    private static final DateTimeFormatter CHECKED = DateTimeFormatter.ofPattern("d MMM, HH:mm", RUSSIAN)
            .withZone(COLLEGE_ZONE);

    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final ExecutorService parsing = Executors.newSingleThreadExecutor();
    private final ExecutorService viewer = Executors.newSingleThreadExecutor();
    private final ExecutorService releaseChecks = Executors.newSingleThreadExecutor();
    private final Map<String, ScheduleExtractor.Result> parsed = new LinkedHashMap<>();
    private final Set<String> pendingParsing = new HashSet<>();
    private final int[] scrollPositions = new int[3];
    private final LinearLayout[] screens = new LinearLayout[3];
    private final ScrollView[] tabScrolls = new ScrollView[3];
    private final boolean[] tabHasData = new boolean[3];
    private final boolean[] dirtyTabs = {true, true, true};
    private static final String[] SETTINGS_PAGES = {
            "Оформление", "Анимации и эффекты", "Расписание",
            "Уведомления и обновления", "Хранилище", "О приложении"
    };
    private static final int NAV_CLEARANCE_DP = 88;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<LessonCard> lessonCards = new ArrayList<>();
    private final Set<String> expandedHomework = new HashSet<>();
    private final Set<String> knownGroups = new TreeSet<>();
    private AppSettings settings;
    private SharedPreferences homework;
    private ConnectivityManager connectivity;
    private boolean watchingNetwork;
    private String networkProblem;
    private boolean visible;
    private int settingsPage = -1;
    private int settingsPageScroll;
    private long archiveSize;
    private String storageMessage;
    private boolean changingStorage;
    private RefreshRequest refreshRequest;
    private NeuralRefreshOverlay refreshOverlay;
    private TextView dayStatus;
    private TextView countdown;
    private LocalDate cardDate;
    private ZoneId cardZone;
    private LocalDate lastCollegeDate;
    private List<LessonTimeline.Entry> timeline = Collections.emptyList();
    private final Runnable clockTick = new Runnable() {
        @Override public void run() {
            if (!visible) return;
            updateClock();
            main.postDelayed(this, 1000 - System.currentTimeMillis() % 1000);
        }
    };
    private final ConnectivityManager.NetworkCallback networkCallback = new ConnectivityManager.NetworkCallback() {
        @Override public void onAvailable(Network network) { main.post(MainActivity.this::updateNetwork); }
        @Override public void onLost(Network network) { main.post(MainActivity.this::updateNetwork); }
        @Override public void onCapabilitiesChanged(Network network, android.net.NetworkCapabilities capabilities) {
            main.post(MainActivity.this::updateNetwork);
        }
    };
    private final BroadcastReceiver archiveChanges = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (!loadingCache && !refreshing && !changingStorage) reloadArchive();
        }
    };
    private final BroadcastReceiver clockChanges = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { updateClock(); }
    };
    private ScheduleRepository repository;
    private ScheduleExtractor extractor;
    private List<ScheduleRepository.Day> days = Collections.emptyList();
    private LocalDate selectedDay;
    private boolean pickedDate;
    private String selectedGroup;
    private int tab;
    private boolean refreshing;
    private ScheduleSearchDialog searchDialog;
    private boolean loadingCache = true;
    private boolean destroyed;
    private long lastChecked;
    private String updateProblem;
    private String failedParsingKey;
    private String pendingRefreshRevision;
    private ScheduleExtractor.Result previousRefreshTable;
    private String originalFormat;
    private int originalPage;
    private Bundle originalViewport;
    private ScheduleUi ui;
    private FrameLayout root;
    private FrameLayout appSurface;
    private GestureContent content;
    private ScheduleUi.GlassNavigation navigation;
    private ScrollView scroll;
    private boolean scrollHasData;
    private ScheduleOriginalView original;
    private ValueAnimator tabAnimation;
    private View slidingOut;
    private SettingsContainerTransform settingsTransform;
    private ScrollView transformingSettingsList;
    private final View[] settingsRows = new View[SETTINGS_PAGES.length];
    private boolean animateNextCards = true;
    private boolean checkingRelease;
    private String releaseStatus;
    private ReleaseUpdate release;
    private TextView checkReleaseButton;
    private TextView releaseStatusView;
    private TextView openReleaseButton;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        settings = new AppSettings(this);
        homework = getSharedPreferences("schedule_homework", MODE_PRIVATE);
        selectedGroup = settings.group();
        String savedDatePreference = settings.selectedDate();
        if (savedDatePreference != null) {
            try {
                selectedDay = LocalDate.parse(savedDatePreference);
                pickedDate = true;
            } catch (java.time.format.DateTimeParseException invalid) {
                settings.setSelectedDate(null);
            }
        }
        connectivity = getSystemService(ConnectivityManager.class);
        networkProblem = ScheduleBackground.networkProblem(this);
        lastCollegeDate = LocalDate.now(COLLEGE_ZONE);
        ScheduleBackground.configure(this);
        if (state != null) {
            tab = state.getInt("tab");
            settingsPage = state.getInt("settingsPage", -1);
            settingsPageScroll = state.getInt("settingsPageScroll");
            String savedDate = state.getString("day");
            if (savedDate != null) selectedDay = LocalDate.parse(savedDate);
            pickedDate = state.getBoolean("pickedDate");
            int[] savedScroll = state.getIntArray("scroll");
            if (savedScroll != null) System.arraycopy(savedScroll, 0, scrollPositions, 0, scrollPositions.length);
            ArrayList<String> expanded = state.getStringArrayList("expandedHomework");
            if (expanded != null) expandedHomework.addAll(expanded);
            originalFormat = state.getString("original");
            originalPage = state.getInt("originalPage");
            originalViewport = state.getBundle("originalViewport");
            releaseStatus = state.getString("releaseStatus");
            String releaseTag = state.getString("releaseTag");
            if (releaseTag != null) release = new ReleaseUpdate(releaseTag, BuildConfig.VERSION_NAME);
        }
        repository = new ScheduleRepository(getApplicationContext());
        extractor = new ScheduleExtractor(getApplicationContext());
        makeShell();
        render(null);
        if (state != null && state.getBoolean("checkingRelease")) checkRelease();
        network.execute(() -> {
            List<ScheduleRepository.Day> cached;
            try {
                cached = repository.load();
            } catch (Exception failure) {
                cached = Collections.emptyList();
            }
            long checked = repository.lastChecked();
            long size = readArchiveSize();
            List<ScheduleRepository.Day> initial = cached;
            runOnUiThread(() -> {
                if (destroyed) return;
                loadingCache = false;
                lastChecked = checked;
                archiveSize = size;
                applyDays(initial);
                rebuildReminders();
                if (settings.background() && ScheduleBackground.mayUseNetwork(this)) {
                    startRefresh(false);
                } else {
                    renderData();
                }
            });
        });
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        rememberScroll();
        rememberOriginal();
        state.putInt("tab", tab);
        state.putInt("settingsPage", settingsPage);
        state.putInt("settingsPageScroll", settingsPageScroll);
        if (selectedDay != null) state.putString("day", selectedDay.toString());
        state.putBoolean("pickedDate", pickedDate);
        state.putIntArray("scroll", scrollPositions.clone());
        state.putStringArrayList("expandedHomework", new ArrayList<>(expandedHomework));
        state.putString("original", originalFormat);
        state.putInt("originalPage", originalPage);
        state.putBundle("originalViewport", originalViewport);
        state.putBoolean("checkingRelease", checkingRelease);
        if (!checkingRelease) state.putString("releaseStatus", releaseStatus);
        if (release != null) state.putString("releaseTag", release.tag);
        super.onSaveInstanceState(state);
    }

    @Override protected void onStart() {
        super.onStart();
        visible = true;
        syncScheduleSearchDialog();
        updateNetwork();
        if (connectivity != null && !watchingNetwork) {
            connectivity.registerDefaultNetworkCallback(networkCallback);
            watchingNetwork = true;
        }
        IntentFilter filter = new IntentFilter(Intent.ACTION_TIME_CHANGED);
        filter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        filter.addAction(Intent.ACTION_DATE_CHANGED);
        registerReceiver(clockChanges, filter);
        watchArchiveChanges();
        clockTick.run();
        if (!loadingCache) reloadArchive();
    }

    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
    private void watchArchiveChanges() {
        IntentFilter filter = new IntentFilter(ScheduleBackground.ARCHIVE_UPDATED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(archiveChanges, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            // Before API 33, a signature permission protects this receiver.
            registerReceiver(archiveChanges, filter, ScheduleBackground.INTERNAL_ARCHIVE_UPDATE, null);
        }
    }

    @Override protected void onStop() {
        visible = false;
        cancelManualRefresh();
        syncScheduleSearchDialog();
        if (content != null) content.cancelGesture();
        main.removeCallbacks(clockTick);
        if (watchingNetwork) {
            connectivity.unregisterNetworkCallback(networkCallback);
            watchingNetwork = false;
        }
        unregisterReceiver(clockChanges);
        unregisterReceiver(archiveChanges);
        super.onStop();
    }

    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        rememberScroll();
        rememberOriginal();
        makeShell();
        render(null);
    }

    @Override protected void onDestroy() {
        destroyed = true;
        cancelManualRefresh();
        syncScheduleSearchDialog();
        finishTabTransition();
        if (original != null) original.close();
        network.shutdownNow();
        parsing.shutdownNow();
        viewer.shutdownNow();
        releaseChecks.shutdownNow();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (refreshOverlay != null) {
            refreshOverlay.cancel();
        } else if (tab == SCHEDULE && originalFormat != null) {
            leaveOriginal();
        } else if (tab == SETTINGS && settingsPage >= 0) {
            openSettingsPage(-1);
        } else if (tab != SCHEDULE) {
            switchTab(SCHEDULE);
        } else {
            super.onBackPressed();
        }
    }

    private void makeShell() {
        if (content != null) {
            cancelManualRefresh();
            if (searchDialog != null) searchDialog.dismiss();
            searchDialog = null;
            finishTabTransition();
            java.util.Arrays.fill(screens, null);
            java.util.Arrays.fill(tabScrolls, null);
            java.util.Arrays.fill(dirtyTabs, true);
            if (original != null) original.close();
            original = null;
            lessonCards.clear();
            cardDate = null;
            dayStatus = null;
            countdown = null;
            checkReleaseButton = null;
            releaseStatusView = null;
            openReleaseButton = null;
        }
        ui = new ScheduleUi(this, settings.mode(), settings.palette(), settings.textScale(),
                settings.compact(), settings.animationScale(), settings.glass());
        Window window = getWindow();
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) {
            window.setStatusBarContrastEnforced(false);
            window.setNavigationBarContrastEnforced(false);
        }
        View decor = window.getDecorView();
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
            WindowInsetsController controller = window.getInsetsController();
            int bars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            if (controller != null) controller.setSystemBarsAppearance(ui.dark ? 0 : bars, bars);
        } else {
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            if (!ui.dark) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            decor.setSystemUiVisibility(flags);
        }

        root = new FrameLayout(this);
        root.setBackgroundColor(ui.background);
        FrameLayout shell = new FrameLayout(this);
        appSurface = shell;
        shell.setBackgroundColor(ui.background);
        shell.setClipChildren(false);
        shell.setClipToPadding(false);
        shell.setOnApplyWindowInsetsListener((view, insets) -> {
            boolean keyboardVisible;
            if (Build.VERSION.SDK_INT >= 30) {
                Insets edges = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                int keyboard = insets.getInsets(WindowInsets.Type.ime()).bottom;
                view.setPadding(edges.left, edges.top, edges.right, Math.max(edges.bottom, keyboard));
                keyboardVisible = insets.isVisible(WindowInsets.Type.ime());
            } else {
                view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
                keyboardVisible = insets.getSystemWindowInsetBottom() > insets.getStableInsetBottom();
            }
            int visibility = keyboardVisible ? View.INVISIBLE : View.VISIBLE;
            if (navigation.getVisibility() != visibility) {
                navigation.setVisibility(visibility);
                updateNavClearance();
            }
            return insets;
        });
        content = new GestureContent();
        settingsTransform = new SettingsContainerTransform(content, ui);
        java.util.Arrays.fill(settingsRows, null);
        shell.addView(content, new FrameLayout.LayoutParams(-1, -1));
        navigation = new ScheduleUi.GlassNavigation(ui, tab, this::switchTab);
        FrameLayout.LayoutParams navParams = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        navParams.setMargins(ui.dp(15), 0, ui.dp(15), ui.dp(8));
        shell.addView(navigation, navParams);
        navigation.setBackdrop(content);
        navigation.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (bottom - top != oldBottom - oldTop) updateNavClearance();
        });
        root.addView(shell, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        shell.requestApplyInsets();
    }

    private void switchTab(int nextTab) {
        if (tab == nextTab) {
            if (tab == SCHEDULE && originalFormat != null) leaveOriginal();
            return;
        }
        showTab(nextTab, null);
    }

    private void showTab(int nextTab, Motion motion) {
        rememberScroll();
        if (settingsTransform.isRunning()) settingsTransform.finish();
        if (refreshOverlay != null) cancelManualRefresh();
        int previous = tab;
        View outgoing = screens[previous];
        tab = nextTab;
        if (dirtyTabs[tab]) render(motion);
        scroll = tabScrolls[tab];
        scrollHasData = tabHasData[tab];
        navigation.select(tab);
        if (previous != tab) slideTabs(outgoing, Integer.signum(tab - previous));
        syncScheduleSearchDialog();
    }

    private void slideTabs(View outgoing, int direction) {
        View incoming = screens[tab];
        boolean reversing = slidingOut == incoming;
        ValueAnimator running = tabAnimation;
        tabAnimation = null;
        if (running != null) running.cancel();
        int width = content.getWidth();
        long duration = ui.duration(250);
        if (outgoing == null || width == 0 || duration == 0) {
            finishTabTransition();
            return;
        }
        if (content.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL) direction = -direction;
        for (View screen : screens) {
            if (screen != null && screen != incoming && screen != outgoing) screen.setVisibility(View.GONE);
        }
        float targetOffset = direction * width;
        float from = reversing ? incoming.getTranslationX() : targetOffset;
        float oldFrom = reversing ? outgoing.getTranslationX() : 0f;
        incoming.setTranslationX(from);
        outgoing.setTranslationX(oldFrom);
        incoming.setVisibility(View.VISIBLE);
        outgoing.setVisibility(View.VISIBLE);
        incoming.bringToFront();
        outgoing.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        incoming.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        navigation.setBackdropFrozen(true);
        slidingOut = outgoing;
        tabAnimation = ValueAnimator.ofFloat(0f, 1f);
        tabAnimation.setInterpolator(ScheduleUi.EASE);
        tabAnimation.setDuration(duration);
        tabAnimation.addUpdateListener(animation -> {
            float progress = (float) animation.getAnimatedValue();
            incoming.setTranslationX(from * (1f - progress));
            outgoing.setTranslationX(oldFrom + (-targetOffset - oldFrom) * progress);
        });
        tabAnimation.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                if (tabAnimation == animation) {
                    tabAnimation = null;
                    finishTabTransition();
                }
            }
        });
        tabAnimation.start();
    }

    private void finishTabTransition() {
        ValueAnimator running = tabAnimation;
        tabAnimation = null;
        if (settingsTransform != null) settingsTransform.finish();
        slidingOut = null;
        if (running != null) running.cancel();
        for (int i = 0; i < screens.length; i++) {
            if (screens[i] == null) continue;
            screens[i].setTranslationX(0f);
            screens[i].setVisibility(i == tab ? View.VISIBLE : View.GONE);
            screens[i].setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        }
        if (navigation != null) navigation.setBackdropFrozen(false);
    }

    private void rememberScroll() {
        if (scroll != null && scrollHasData && scroll.isLaidOut()) {
            if (tab == SETTINGS && settingsPage >= 0) settingsPageScroll = scroll.getScrollY();
            else scrollPositions[tab] = scroll.getScrollY();
        }
    }

    private void rememberOriginal() {
        if (original != null) {
            originalPage = original.currentPage();
            originalViewport = original.viewport();
        }
    }

    private void render(Motion motion) {
        if (tab == SETTINGS && settingsTransform.isRunning()) settingsTransform.finish();
        boolean changeLessons = tab == SCHEDULE && (motion == Motion.DATE || motion == Motion.GROUP);
        if (tab == SCHEDULE) {
            lessonCards.clear();
            timeline = Collections.emptyList();
            cardDate = null;
            dayStatus = null;
            countdown = null;
            if (original != null) {
                original.close();
                original = null;
            }
        }
        scroll = null;
        scrollHasData = false;
        LinearLayout screen = screens[tab];
        if (screen == null) {
            screen = column();
            screens[tab] = screen;
            content.addView(screen, new FrameLayout.LayoutParams(-1, -1));
        } else {
            screen.removeAllViews();
        }
        screen.setVisibility(View.VISIBLE);
        dirtyTabs[tab] = false;
        ScheduleRepository.Day day = currentDay();
        if (tab == SCHEDULE && originalFormat != null && day != null) {
            File source = "PDF".equals(originalFormat) ? day.pdf : day.png;
            if (source != null) addOriginal(screen, day, source);
            else originalFormat = null;
        }
        if (originalFormat == null || tab != SCHEDULE || day == null) {
            if (tab == SCHEDULE) {
                addHeader(screen, "Расписание", null, settings.get(Toggle.REFRESH_BUTTON) ? Icon.REFRESH : -1,
                        "Обновить расписание", () -> startRefresh(true));
                addSchedule(screen, day, changeLessons ? motion : null);
            } else if (tab == ARCHIVE) {
                addHeader(screen, "Архив", null, -1, null, null);
                addArchive(screen);
            } else {
                boolean nested = settingsPage >= 0;
                addHeader(screen, nested ? SETTINGS_PAGES[settingsPage] : "Настройки", null,
                        nested ? Icon.LEFT : -1, "Назад к настройкам", () -> openSettingsPage(-1));
                addSettings(screen);
            }
            if (scroll != null) {
                ScrollView destination = scroll;
                int offset = tab == SETTINGS && settingsPage >= 0 ? settingsPageScroll : scrollPositions[tab];
                destination.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                    @Override public void onLayoutChange(View view, int left, int top, int right, int bottom,
                                                         int oldLeft, int oldTop, int oldRight, int oldBottom) {
                        destination.removeOnLayoutChangeListener(this);
                        destination.scrollTo(0, offset);
                    }
                });
            }
        }
        tabScrolls[tab] = scroll;
        tabHasData[tab] = scrollHasData;
        screen.bringToFront();
        navigation.invalidateBackdrop();
        if (motion != null && !changeLessons && motion != Motion.ORIGINAL && screen.getChildCount() > 0) {
            ui.animate(screen.getChildAt(screen.getChildCount() - 1), motion);
        }
        syncScheduleSearchDialog();
    }

    private void addHeader(LinearLayout screen, String title, String subtitle, int icon,
                           String description, Runnable action) {
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(ui.dp(18), ui.dp(7), ui.dp(15), ui.dp(7));
        header.setMinimumHeight(ui.dp(68));
        if (icon == Icon.LEFT) header.addView(iconButton(icon, description, action), squareParams(ui.dp(48), 0, 8));
        LinearLayout titleBlock = column();
        TextView heading = ui.text(title, 27, ui.ink, true);
        markHeading(heading);
        titleBlock.addView(heading);
        if (subtitle != null) addWithTop(titleBlock, ui.text(subtitle, 13, ui.muted, false), 3);
        header.addView(titleBlock, new LinearLayout.LayoutParams(0, -2, 1));
        if (icon == Icon.REFRESH) header.addView(iconButton(icon, description, action), squareParams(ui.dp(48), 8, 0));
        screen.addView(header, new LinearLayout.LayoutParams(-1, -2));
    }

    private FrameLayout iconButton(int type, String description, Runnable click) {
        FrameLayout button = new FrameLayout(this);
        button.setBackground(ui.clickable(ui.surface, 16, ui.stroke));
        button.setContentDescription(description);
        button.setFocusable(true);
        button.setOnClickListener(v -> click.run());
        Icon icon = new Icon(ui, type, ui.accent);
        FrameLayout.LayoutParams iconParams = new FrameLayout.LayoutParams(ui.dp(26), ui.dp(26), Gravity.CENTER);
        button.addView(icon, iconParams);
        return button;
    }

    private void addSchedule(LinearLayout screen, ScheduleRepository.Day day, Motion selectionMotion) {
        FrameLayout sheet = new FrameLayout(this);
        screen.addView(sheet, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout page = scrolling(sheet);
        if (day == null) {
            boolean waiting = loadingCache || refreshing;
            String title = waiting ? "Загрузка расписания…"
                    : updateProblem != null ? "Не удалось обновить расписание" : "Расписание ещё не загружено";
            page.addView(notice(title, waiting ? "Ищем доступные документы расписания."
                    : settings.get(Toggle.REFRESH_BUTTON) ? "Потяните вниз или нажмите кнопку обновления."
                    : "Потяните вниз, чтобы обновить расписание."));
            addWithTop(page, updateStatus(), 9);
            if (waiting) ui.animate(page, Motion.LOADING);
            return;
        }

        ScheduleExtractor.Result table = parsed.get(revision(day));
        if (table == null && revision(day).equals(pendingRefreshRevision)) table = previousRefreshTable;
        String group = table == null ? selectedGroup : resolvedGroup(table);
        page.addView(scheduleControls(day, table, group, selectionMotion));
        dayStatus = ui.text("", 14, ui.ink, true);
        markHeading(dayStatus);
        addWithTop(page, dayStatus, 12);
        setText(dayStatus, dayLabel(day.date, null, ZonedDateTime.now()));
        addWithTop(page, updateStatus(), 9);
        addWithTop(page, originalButton(day), 12);
        LinearLayout lessonContent = column();
        page.addView(lessonContent, new LinearLayout.LayoutParams(-1, -2));
        addLessons(lessonContent, day, table, group);
    }

    private void addLessons(LinearLayout page, ScheduleRepository.Day day,
                            ScheduleExtractor.Result table, String group) {
        if (table == null) {
            boolean failed = revision(day).equals(failedParsingKey);
            String title = failed ? "Таблицу не удалось прочитать" : "Готовим таблицу…";
            String body = failed ? "Откройте оригинал расписания." : "Обрабатываем сохранённое расписание.";
            View state = notice(title, body);
            addWithTop(page, state, 12);
            if (!failed) ui.animate(state, Motion.LOADING);
            return;
        }
        scrollHasData = true;
        if (table.warning != null) {
            TextView warning = ui.text(table.warning, 13, ui.warning, false);
            warning.setLineSpacing(ui.dp(2), 1f);
            warning.setPadding(ui.dp(3), 0, ui.dp(3), 0);
            addWithTop(page, warning, 9);
        }
        if (group == null || table.groups.isEmpty()) {
            addWithTop(page, notice("Таблицу не удалось прочитать", "Откройте оригинал расписания."), 12);
            return;
        }
        List<ScheduleExtractor.Lesson> rows = table.groups.get(group);
        if (rows == null) {
            addWithTop(page, notice("Группа " + group + " не найдена",
                    "Выберите другую группу или сверьтесь с оригиналом расписания."), 12);
            return;
        }
        if (rows.isEmpty()) {
            setText(dayStatus, "Занятий нет");
            addWithTop(page, notice("В расписании группы нет занятий", "При необходимости сверьтесь с оригиналом."), 12);
            return;
        }
        showCards(page, day.date, group, rows);
    }

    private LinearLayout scheduleControls(ScheduleRepository.Day day, ScheduleExtractor.Result table,
                                          String group, Motion selectionMotion) {
        LinearLayout controls = new LinearLayout(this);
        controls.setBaselineAligned(false);
        String weekday = WEEKDAY.format(day.date);
        String capitalized = weekday.substring(0, 1).toUpperCase(RUSSIAN) + weekday.substring(1);
        String dateTitle = day.date.getYear() == LocalDate.now(COLLEGE_ZONE).getYear()
                ? DATE.format(day.date) : FULL_DATE.format(day.date);
        LinearLayout date = selector(capitalized, dateTitle, !days.isEmpty(), true,
                selectionMotion == Motion.DATE, this::chooseDate);
        boolean anotherGroupAvailable = table != null && !table.groups.isEmpty()
                && (table.groups.size() > 1 || (group != null && !table.groups.containsKey(group)));
        LinearLayout groups = selector("Группа", group == null ? "—" : group,
                anotherGroupAvailable, false, selectionMotion == Motion.GROUP, () -> chooseGroup(table));
        if (ui.stackedTable) {
            controls.setOrientation(LinearLayout.VERTICAL);
            controls.addView(date, new LinearLayout.LayoutParams(-1, -2));
            addWithTop(controls, groups, 8);
        } else {
            LinearLayout.LayoutParams first = new LinearLayout.LayoutParams(0, -1, 1);
            first.rightMargin = ui.dp(8);
            controls.addView(date, first);
            controls.addView(groups, new LinearLayout.LayoutParams(0, -1, 1));
        }
        return controls;
    }

    private LinearLayout selector(String label, String value, boolean selectable, boolean date,
                                  boolean changed, Runnable action) {
        LinearLayout box = new LinearLayout(this);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setMinimumHeight(ui.dp(65));
        box.setPadding(ui.dp(12), ui.dp(9), ui.dp(9), ui.dp(9));
        box.setBackground(selectable ? ui.clickable(ui.surface, 19, ui.stroke) : ui.rounded(ui.surface, 19, ui.stroke));
        LinearLayout text = column();
        text.addView(ui.text(label, 12, ui.muted, false));
        TextView selected = ui.text(value, date ? 18 : 16, ui.ink, true);
        selected.setMaxLines(2);
        selected.setEllipsize(TextUtils.TruncateAt.END);
        addWithTop(text, selected, 4);
        if (changed) ui.animate(selected, date ? Motion.DATE : Motion.GROUP);
        if (date) {
            View underline = new View(this);
            underline.setBackground(ui.rounded(ui.accent, 2, 0));
            LinearLayout.LayoutParams lineParams = new LinearLayout.LayoutParams(ui.dp(24), ui.dp(2));
            lineParams.topMargin = ui.dp(4);
            text.addView(underline, lineParams);
            long duration = changed ? ui.duration(240) : 0;
            if (duration > 0) {
                underline.setScaleX(.3f);
                underline.animate().scaleX(1f).setDuration(duration)
                        .setInterpolator(ScheduleUi.EASE).start();
            }
        }
        box.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        if (selectable) {
            box.addView(new Icon(ui, Icon.DOWN, ui.accent), new LinearLayout.LayoutParams(ui.dp(20), ui.dp(23)));
            box.setFocusable(true);
            box.setOnClickListener(v -> {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                action.run();
            });
            box.setContentDescription(label + ", " + value + ". Выбрать");
        }
        return box;
    }

    private View updateStatus() {
        LinearLayout block = column();
        if (networkProblem != null) {
            addWithTop(block, ui.text(networkProblem, 13, ui.warning, true), 4);
        }
        if (loadingCache) {
            addWithTop(block, ui.text("Читаем локальный архив…", 13, ui.muted, false), 4);
        }
        if (lastChecked > 0) {
            addWithTop(block, ui.text("Последняя проверка · " + CHECKED.format(Instant.ofEpochMilli(lastChecked)),
                    12, ui.muted, false), 4);
        }
        if (updateProblem != null && !refreshing) {
            TextView detail = ui.text(updateProblem, 13, ui.warning, false);
            detail.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            addWithTop(block, detail, 4);
            ui.animate(detail, Motion.STATUS);
        }
        return block;
    }

    private View originalButton(ScheduleRepository.Day day) {
        return ui.button("Оригинал", true, () -> {
            rememberScroll();
            originalFormat = day.pdf != null ? "PDF" : "PNG";
            originalPage = 0;
            originalViewport = null;
            render(Motion.ORIGINAL);
        });
    }

    private void addOriginal(LinearLayout screen, ScheduleRepository.Day day, File file) {
        addHeader(screen, "Оригинал", FULL_DATE.format(day.date) + " · " + originalFormat,
                Icon.LEFT, "Вернуться к расписанию", this::leaveOriginal);
        original = new ScheduleOriginalView(ui, file, "PDF".equals(originalFormat), viewer,
                originalPage, originalViewport);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, 0, 1);
        params.setMargins(ui.dp(15), 0, ui.dp(15), navClearance());
        screen.addView(original, params);
    }

    private void leaveOriginal() {
        originalFormat = null;
        originalPage = 0;
        originalViewport = null;
        render(Motion.ORIGINAL);
    }

    private void showCards(LinearLayout page, LocalDate date, String group, List<ScheduleExtractor.Lesson> lessons) {
        cardDate = date;
        cardZone = ZoneId.systemDefault();
        timeline = LessonTimeline.sorted(date, cardZone, lessons);
        if (settings.countdown()) {
            countdown = ui.text("", 14, ui.accent, true);
            addWithTop(page, countdown, spacing(7));
        }
        Map<String, Integer> slotOccurrences = new LinkedHashMap<>();
        for (LessonTimeline.Entry entry : timeline) {
            String homeworkKey = null;
            if (!entry.lesson.merged) {
                String slot = Uri.encode(entry.lesson.number) + "/" + (entry.start == null
                        ? Uri.encode(entry.lesson.subject) : entry.start.toLocalTime().toString());
                int occurrence = slotOccurrences.merge(slot, 1, Integer::sum);
                homeworkKey = date + "/" + Uri.encode(group) + "/" + slot + "/" + occurrence;
            }
            LessonCard card = new LessonCard(entry, homeworkKey);
            lessonCards.add(card);
            addWithTop(page, card.layout, spacing(9));
        }
        if (animateNextCards) {
            animateNextCards = false;
            animateVisibleCards(page, new ArrayList<>(lessonCards), scroll);
        }
        updateTimeline(ZonedDateTime.now(cardZone));
    }

    private void animateVisibleCards(LinearLayout page, List<LessonCard> cards, ScrollView viewport) {
        if (ui.duration(Motion.CARD.millis) == 0) return;
        ViewTreeObserver observer = page.getViewTreeObserver();
        observer.addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                (observer.isAlive() ? observer : viewport.getViewTreeObserver()).removeOnPreDrawListener(this);
                if (!page.isShown()) return true;
                int[] location = new int[2];
                viewport.getLocationOnScreen(location);
                int top = location[1];
                int bottom = top + viewport.getHeight() - viewport.getPaddingBottom();
                int index = 0;
                for (LessonCard card : cards) {
                    card.layout.getLocationOnScreen(location);
                    if (location[1] >= bottom) break;
                    if (location[1] + card.layout.getHeight() <= top) continue;
                    ui.animate(card.layout, Motion.CARD, 20L * index++);
                    if (index == 4) break;
                }
                return true;
            }
        });
    }

    private final class LessonCard {
        final LessonTimeline.Entry entry;
        final SchedulePalette.LessonColors colors;
        final LinearLayout layout = column();
        final TextView label;
        final TextView subject;
        final TextView detail;
        final TextView time;
        LessonTimeline.State previous;

        LessonCard(LessonTimeline.Entry entry, String homeworkKey) {
            this.entry = entry;
            ScheduleExtractor.Lesson lesson = entry.lesson;
            colors = switch (lesson.kind) {
                case ONLINE -> ui.onlineLesson;
                case LUNCH -> ui.lunch;
                case REGULAR -> null;
            };
            int vertical = spacing(13);
            layout.setPadding(ui.dp(15), ui.dp(vertical), ui.dp(15), ui.dp(vertical));
            LinearLayout header = new LinearLayout(MainActivity.this);
            header.setGravity(Gravity.CENTER_VERTICAL);
            layout.addView(header, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout summary = column();
            header.addView(summary, new LinearLayout.LayoutParams(0, -2, 1));
            label = ui.text("", 12, ui.accent, true);
            summary.addView(label);
            time = ui.mono(lesson.time.replaceAll(" *[–—-] *", " – "), 16, ui.ink, true);
            if (!lesson.time.isEmpty()) addWithTop(summary, time, spacing(5));
            subject = ui.text(lesson.subject.isEmpty() ? "Занятие" : lesson.subject, 17, ui.ink, true);
            addWithTop(summary, subject, spacing(4));
            String metadata = lesson.number.isEmpty() ? "" : "Пара " + lesson.number;
            if (lesson.hasRoomDetails()) metadata += (metadata.isEmpty() ? "" : "  ·  ") + "Ауд. " + lesson.room;
            detail = ui.text(metadata, 13, colors == null ? ui.muted : colors.muted, false);
            if (!metadata.isEmpty()) addWithTop(summary, detail, spacing(5));
            if (homeworkKey != null) addHomework(header, homeworkKey);
        }

        private void addHomework(LinearLayout header, String key) {
            Icon chevron = new Icon(ui, Icon.DOWN, colors == null ? ui.accent : colors.accent);
            header.addView(chevron, squareParams(ui.dp(26), 8, 0));
            header.setForeground(ui.clickable(Color.TRANSPARENT, 12, 0));
            header.setFocusable(true);
            if (Build.VERSION.SDK_INT >= 28) header.setScreenReaderFocusable(true);

            LinearLayout editor = column();
            addWithTop(layout, editor, spacing(12));
            EditText input = new EditText(MainActivity.this);
            input.setId(View.generateViewId());
            input.setTextColor(ui.ink);
            input.setTextSize(15 * settings.textScale() / 100f);
            input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                    | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            input.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
            input.setGravity(Gravity.TOP | Gravity.START);
            input.setMinHeight(ui.dp(72));
            input.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
            input.setBackground(ui.rounded(ui.background, 12, ui.stroke));
            input.setText(homework.getString(key, ""));

            TextView title = ui.text("Домашнее задание", 14, ui.ink, true);
            title.setLabelFor(input.getId());
            editor.addView(title);
            addWithTop(editor, input, 6);
            input.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence value, int start, int before, int count) {
                    SharedPreferences.Editor change = homework.edit();
                    if (value.length() == 0) change.remove(key);
                    else change.putString(key, value.toString());
                    change.apply();
                }
                @Override public void afterTextChanged(Editable value) {}
            });

            boolean expanded = expandedHomework.contains(key);
            editor.setVisibility(expanded ? View.VISIBLE : View.GONE);
            chevron.setRotation(expanded ? 180f : 0f);
            updateHomeworkState(header, expanded);
            header.setOnClickListener(view -> {
                boolean open = editor.getVisibility() != View.VISIBLE;
                if (open) expandedHomework.add(key);
                else expandedHomework.remove(key);
                if (!open && input.hasFocus()) {
                    InputMethodManager keyboard = getSystemService(InputMethodManager.class);
                    if (keyboard != null) keyboard.hideSoftInputFromWindow(input.getWindowToken(), 0);
                    header.requestFocus();
                }
                long duration = ui.duration(210);
                if (duration > 0) {
                    TransitionManager.beginDelayedTransition((ViewGroup) layout.getParent(),
                            new ChangeBounds().setDuration(duration).setInterpolator(ScheduleUi.EASE));
                    chevron.animate().rotation(open ? 180f : 0f).setDuration(duration)
                            .setInterpolator(ScheduleUi.EASE).start();
                } else {
                    chevron.setRotation(open ? 180f : 0f);
                }
                editor.setVisibility(open ? View.VISIBLE : View.GONE);
                updateHomeworkState(header, open);
            });
        }

        private void updateHomeworkState(View header, boolean expanded) {
            if (Build.VERSION.SDK_INT >= 30) {
                header.setStateDescription(expanded ? "Домашнее задание раскрыто" : "Домашнее задание свёрнуто");
            }
        }

        void show(LessonTimeline.State state) {
            if (state == previous) return;
            previous = state;
            boolean current = state == LessonTimeline.State.CURRENT;
            boolean next = state == LessonTimeline.State.NEXT && settings.highlightNext();
            boolean past = state == LessonTimeline.State.PAST;
            boolean dim = past && settings.dimPast();
            String description = current ? "Сейчас" : next ? "Следующая" : dim ? "Завершено" : "";
            if (entry.lesson.kind == ScheduleExtractor.Lesson.Kind.ONLINE) {
                description = description.isEmpty() ? "Онлайн" : "Онлайн · " + description;
            }
            setText(label, description);
            label.setVisibility(description.isEmpty() ? View.GONE : View.VISIBLE);
            if (colors != null) {
                label.setTextColor(colors.accent);
                time.setTextColor(dim ? colors.muted : colors.accent);
                subject.setTextColor(dim ? colors.muted : ui.ink);
                layout.setBackground(ui.rounded(current || next ? colors.highlight : colors.surface,
                        17, colors.accent));
                return;
            }
            label.setTextColor(dim ? ui.muted : ui.accent);
            time.setTextColor(dim ? ui.muted : current || next ? ui.accent : ui.ink);
            subject.setTextColor(dim ? ui.muted : ui.ink);
            layout.setBackground(ui.rounded(current ? ui.tint : dim ? ui.soft : ui.surface,
                    17, current || next ? ui.accent : ui.stroke));
        }
    }

    private void updateClock() {
        LocalDate collegeDate = LocalDate.now(COLLEGE_ZONE);
        if (!collegeDate.equals(lastCollegeDate)) {
            lastCollegeDate = collegeDate;
            if (!pickedDate && originalFormat == null) {
                LocalDate old = selectedDay;
                applyDays(days);
                if (!java.util.Objects.equals(old, selectedDay)) rerenderData();
            }
        }
        if (dayStatus == null || currentDay() == null) return;
        ZonedDateTime now = ZonedDateTime.now();
        if (cardDate == null) return;
        if (!now.getZone().equals(cardZone)) {
            // A time-zone change invalidates the resolved offsets, including overnight lessons.
            rerenderData();
        } else {
            updateTimeline(now);
        }
    }

    private void updateTimeline(ZonedDateTime now) {
        LessonTimeline status = new LessonTimeline(timeline, now);
        for (LessonCard card : lessonCards) card.show(status.state(card.entry, now));
        setText(dayStatus, dayLabel(cardDate, status, now));
        if (countdown == null) return;
        List<String> timers = new ArrayList<>(2);
        if (status.current != null) timers.add("До конца пары · " + duration(now, status.current.end));
        if (status.next != null && !cardDate.isBefore(now.toLocalDate())) {
            timers.add("До начала следующей · " + duration(now, status.next.start));
        }
        String text = String.join("\n", timers);
        setText(countdown, text);
        countdown.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private static String dayLabel(LocalDate date, LessonTimeline status, ZonedDateTime now) {
        if (status != null && status.current != null) return "Идёт занятие";
        if (status != null && status.entries.stream().noneMatch(entry -> !entry.lesson.merged)) {
            return "Занятий нет";
        }
        int order = date.compareTo(now.toLocalDate());
        if (order < 0) return "Учебный день прошёл";
        if (order > 0) return "Предстоящий учебный день";
        if (status == null) return "Сегодня";
        boolean known = status.entries.stream().allMatch(entry -> entry.lesson.merged || entry.end != null);
        if (status.next == null) return known ? "Занятия на сегодня закончились" : "Учебный день";
        boolean started = status.entries.stream().anyMatch(entry ->
                !entry.lesson.merged && entry.end != null && !now.isBefore(entry.end));
        return started ? "Перерыв между занятиями" : "Занятия ещё не начались";
    }

    private static String duration(ZonedDateTime now, ZonedDateTime target) {
        long minutes = LessonTimeline.minutesUntil(now, target);
        if (minutes < 60) return minutes + " мин";
        if (minutes < 1440) return minutes / 60 + " ч " + minutes % 60 + " мин";
        return minutes / 1440 + " д " + minutes % 1440 / 60 + " ч";
    }

    private static void setText(TextView view, String text) {
        if (view != null && !TextUtils.equals(view.getText(), text)) view.setText(text);
    }

    private void chooseDate() {
        List<ScheduleRepository.Day> offeredDays = new ArrayList<>(days);
        LinearLayout body = column();
        body.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8));
        EditText search = new EditText(ui.dialogContext(dialogTheme()));
        search.setSingleLine(true);
        search.setTextColor(ui.ink);
        search.setHintTextColor(ui.muted);
        search.setHint("Число, месяц или ДД.ММ.ГГГГ");
        search.setContentDescription("Поиск по дате");
        search.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        search.setMinHeight(ui.dp(48));
        body.addView(search);
        ScrollView results = new ScrollView(this);
        LinearLayout list = column();
        results.addView(list);
        int height = Math.min(290, getResources().getConfiguration().screenHeightDp / 3);
        body.addView(results, new LinearLayout.LayoutParams(-1, ui.dp(height)));
        AlertDialog dialog = new AlertDialog.Builder(ui.dialogContext(dialogTheme())).setTitle("Дата расписания")
                .setView(body).setNegativeButton("Отмена", null).create();
        Runnable filter = () -> {
            String query = search.getText().toString().trim().toLowerCase(RUSSIAN).replace('/', '.');
            list.removeAllViews();
            for (ScheduleRepository.Day day : offeredDays) {
                String date = FULL_DATE.format(day.date) + " · " + WEEKDAY.format(day.date);
                String numeric = NUMERIC_DATE.format(day.date);
                if (!date.toLowerCase(RUSSIAN).contains(query) && !numeric.contains(query)
                        && !day.date.toString().contains(query)) continue;
                addWithTop(list, settingRow(date, day.date.equals(selectedDay), 0, () -> {
                    dialog.dismiss();
                    openDay(day.date);
                }), 5);
            }
            if (list.getChildCount() == 0) addWithTop(list, ui.text("Даты не найдены", 15, ui.muted, false), 10);
            results.scrollTo(0, 0);
        };
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) { filter.run(); }
            @Override public void afterTextChanged(Editable value) {}
        });
        body.setFocusableInTouchMode(true);
        body.requestFocus();
        filter.run();
        showDialog(dialog);
    }

    private void chooseGroup(ScheduleExtractor.Result table) {
        chooseGroup(new ArrayList<>(table.groups.keySet()), resolvedGroup(table));
    }

    private void chooseGroup(List<String> groups, String current) {
        showDialog(new AlertDialog.Builder(ui.dialogContext(dialogTheme())).setTitle("Основная группа")
                .setSingleChoiceItems(groups.toArray(new String[0]), groups.indexOf(current), (dialog, option) -> {
                    dialog.dismiss();
                    setGroup(groups.get(option));
                }).setNeutralButton("Автовыбор", (dialog, which) -> setGroup(null))
                .setNegativeButton("Отмена", null).create());
    }

    private void setGroup(String group) {
        if (java.util.Objects.equals(group, selectedGroup)) return;
        rememberScroll();
        selectedGroup = group;
        settings.setGroup(group);
        animateNextCards = true;
        if (original == null) dirtyTabs[SCHEDULE] = true;
        render(Motion.GROUP);
        rebuildReminders();
    }

    private int dialogTheme() {
        return ui.dark ? R.style.ScheduleDialogDark : R.style.ScheduleDialogLight;
    }

    private void showDialog(AlertDialog dialog) {
        ui.showDialog(dialog);
    }

    private void addArchive(LinearLayout screen) {
        FrameLayout sheet = new FrameLayout(this);
        screen.addView(sheet, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout box = scrolling(sheet);
        scrollHasData = true;
        box.addView(ui.text("Размер архива · " + sizeLabel(), 14, ui.muted, false));
        addStorageMessage(box);
        if (days.isEmpty()) {
            addWithTop(box, notice(loadingCache ? "Читаем архив…" : "Архив пока пуст",
                    "Скачанные документы можно открыть здесь без интернета."), 10);
            return;
        }
        for (ScheduleRepository.Day day : days) {
            LinearLayout container = column();
            container.setBackground(ui.rounded(ui.surface, 19, ui.stroke));
            container.setPadding(ui.dp(10), ui.dp(3), ui.dp(10), ui.dp(4));
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(ui.dp(3), ui.dp(8), ui.dp(1), ui.dp(8));
            row.setMinimumHeight(ui.dp(64));
            row.setBackground(ui.clickable(ui.surface, 16, 0));
            row.setFocusable(true);
            row.setOnClickListener(view -> openDay(day.date));
            Icon calendar = new Icon(ui, Icon.CALENDAR, ui.accent);
            calendar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            calendar.setBackground(ui.rounded(ui.tint, 14, 0));
            row.addView(calendar, squareParams(ui.dp(38), 0, 10));
            LinearLayout details = column();
            details.addView(ui.text(FULL_DATE.format(day.date), 16, ui.ink, true));
            addWithTop(details, ui.text(WEEKDAY.format(day.date), 13, ui.muted, false), 4);
            row.addView(details, new LinearLayout.LayoutParams(0, -2, 1));
            String format = day.pdf != null && day.png != null ? "PDF · PNG" : day.pdf != null ? "PDF" : "PNG";
            row.addView(ui.mono(format, 11, ui.accent, true));
            row.addView(new Icon(ui, Icon.RIGHT, ui.accent), squareParams(ui.dp(20), 3, 0));
            container.addView(row);
            TextView delete = ui.button("Удалить документ", false, () -> chooseDocumentToDelete(day));
            delete.setTextColor(ui.error);
            delete.setContentDescription("Удалить документ за " + FULL_DATE.format(day.date));
            delete.setEnabled(!changingStorage);
            container.addView(delete);
            addWithTop(box, container, spacing(8));
        }
    }

    private void chooseDocumentToDelete(ScheduleRepository.Day day) {
        if (day.pdf == null || day.png == null) {
            confirmDelete(day.date, day.pdf != null ? "PDF" : "PNG");
            return;
        }
        String[] formats = {"PDF", "PNG"};
        showDialog(new AlertDialog.Builder(ui.dialogContext(dialogTheme())).setTitle("Какой документ удалить?")
                .setItems(formats, (dialog, option) -> confirmDelete(day.date, formats[option]))
                .setNegativeButton("Отмена", null).create());
    }

    private void confirmDelete(LocalDate date, String format) {
        confirm("Удалить " + format + " за " + FULL_DATE.format(date) + "?",
                "Документ исчезнет из локального архива.", "Удалить",
                () -> changeStorage(() -> repository.deleteDocument(date, format.toLowerCase(Locale.ROOT)),
                        "Документ удалён.", true));
    }

    private void confirm(String title, String detail, String action, Runnable onConfirm) {
        showDialog(new AlertDialog.Builder(ui.dialogContext(dialogTheme())).setTitle(title).setMessage(detail)
                .setNegativeButton("Отмена", null).setPositiveButton(action, (dialog, which) -> onConfirm.run())
                .create());
    }

    private String sizeLabel() {
        return Formatter.formatFileSize(this, archiveSize);
    }

    private void addStorageMessage(LinearLayout box) {
        if (storageMessage == null) return;
        TextView status = ui.text(storageMessage, 14, ui.muted, false);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        addWithTop(box, status, 7);
    }

    private void openSettingsPage(int page) {
        if (tab != SETTINGS || page == settingsPage) return;
        if (page < 0 && settingsTransform.isOpening()) {
            settingsPage = -1;
            settingsPageScroll = 0;
            screens[SETTINGS] = (LinearLayout) settingsTransform.listView();
            scroll = tabScrolls[SETTINGS] = transformingSettingsList;
            scrollHasData = tabHasData[SETTINGS] = true;
            settingsTransform.reverseOpening();
            return;
        }
        finishTabTransition();
        rememberScroll();
        int section = page < 0 ? settingsPage : page;
        View outgoing = screens[SETTINGS];
        transformingSettingsList = page >= 0 ? scroll : null;
        screens[SETTINGS] = null;
        settingsPage = page;
        settingsPageScroll = 0;
        render(null);
        navigation.setBackdropFrozen(true);
        settingsTransform.start(outgoing, screens[SETTINGS], settingsRows[section], page >= 0,
                () -> {
                    transformingSettingsList = null;
                    navigation.setBackdropFrozen(false);
                });
    }

    private void addSettings(LinearLayout screen) {
        checkReleaseButton = null;
        releaseStatusView = null;
        openReleaseButton = null;
        FrameLayout sheet = new FrameLayout(this);
        screen.addView(sheet, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout box = scrolling(sheet);
        scrollHasData = true;
        switch (settingsPage) {
            case 0:
                addSetting(box, "Тема", ScheduleUi.MODES[settings.mode()], () ->
                        chooseOption("Тема", ScheduleUi.MODES, settings.mode(),
                                option -> changeNumber(NumberOption.MODE, option, true)));
                addSetting(box, "Цветовая палитра", ScheduleUi.PALETTES[settings.palette()], this::choosePalette);
                addToggle(box, "Компактный режим", Toggle.COMPACT);
                addNumberPicker(box, "Размер текста", NumberOption.TEXT, "%", 85, 100, 115, 130);
                break;
            case 1:
                addNumberPicker(box, "Скорость анимаций", NumberOption.SPEED, "%", 0, 50, 75, 100, 125, 150);
                addToggle(box, "Стеклянные эффекты", Toggle.GLASS);
                break;
            case 2:
                addSetting(box, "Основная группа", selectedGroup == null ? "Автовыбор" : selectedGroup,
                        this::chooseMainGroup);
                addToggle(box, "Показывать кнопку обновления", Toggle.REFRESH_BUTTON);
                addToggle(box, "Показывать обратный отсчёт", Toggle.COUNTDOWN);
                addToggle(box, "Приглушать прошедшие пары", Toggle.DIM_PAST);
                addToggle(box, "Выделять следующую пару", Toggle.HIGHLIGHT_NEXT);
                break;
            case 3:
                addToggle(box, "Уведомления об изменениях", Toggle.NOTIFY_CHANGES);
                addToggle(box, "Уведомления перед занятиями", Toggle.NOTIFY_LESSONS);
                addNumberPicker(box, "Время уведомления", NumberOption.REMINDER, " мин", 5, 10, 15, 20, 30, 45, 60);
                addNumberPicker(box, "Периодичность фоновой проверки", NumberOption.PERIOD, " мин",
                        15, 30, 60, 120, 180, 360, 720, 1440);
                addToggle(box, "Фоновая проверка", Toggle.BACKGROUND);
                addToggle(box, "Обновление только через Wi-Fi", Toggle.WIFI_ONLY);
                break;
            case 4:
                addWithTop(box, notice("Локальный архив", sizeLabel()), 0);
                addStorageMessage(box);
                addSetting(box, "Очистить архив", null, () -> confirm("Очистить локальный архив?",
                        "Все сохранённые PDF и PNG будут удалены.", "Очистить",
                        () -> changeStorage(repository::clearArchive, "Архив очищен.", true)));
                addSetting(box, "Очистить временный кэш", null, () -> confirm("Очистить временный кэш?",
                        "Будут удалены временные файлы загрузки и распознавания.", "Очистить",
                        () -> changeStorage(this::clearTemporaryCache, "Временный кэш очищен.", false)));
                break;
            case 5:
                addWithTop(box, notice("Версия", BuildConfig.VERSION_NAME), 0);
                addReleaseCheck(box);
                addSetting(box, "История изменений", null, () -> showDialog(new AlertDialog.Builder(ui.dialogContext(dialogTheme()))
                        .setTitle("Версия " + BuildConfig.VERSION_NAME)
                        .setMessage("Подразделы настроек раскрываются из выбранной строки. "
                                + "Ручная проверка расписания показывает результат и позволяет повторить запрос при ошибке.")
                        .setPositiveButton("Готово", null).create()));
                addSetting(box, "Источник расписания", "Сайт ЧХТК", () -> showDialog(
                        new AlertDialog.Builder(ui.dialogContext(dialogTheme())).setTitle("Источник расписания")
                                .setMessage(ScheduleRepository.SCHEDULE_PAGE).setPositiveButton("Готово", null).create()));
                break;
            default:
                for (int i = 0; i < SETTINGS_PAGES.length; i++) {
                    int page = i;
                    settingsRows[i] = addSetting(box, SETTINGS_PAGES[i], null, () -> openSettingsPage(page));
                }
                break;
        }
    }

    private void addReleaseCheck(LinearLayout box) {
        checkReleaseButton = ui.button("Проверить обновления", true, this::checkRelease);
        addWithTop(box, checkReleaseButton, spacing(7));
        releaseStatusView = ui.text("", 14, ui.muted, false);
        releaseStatusView.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        addWithTop(box, releaseStatusView, spacing(7));
        openReleaseButton = ui.button("Открыть релиз на GitHub", false, this::openRelease);
        addWithTop(box, openReleaseButton, spacing(7));
        showReleaseStatus();
    }

    private void checkRelease() {
        if (checkingRelease) return;
        checkingRelease = true;
        release = null;
        releaseStatus = "Проверяем релизы на GitHub…";
        showReleaseStatus();
        releaseChecks.execute(() -> {
            ReleaseUpdate result = null;
            try {
                result = ReleaseUpdate.latest(BuildConfig.VERSION_NAME);
            } catch (IOException ignored) {
                // The inline status offers a retry through the same button.
            }
            ReleaseUpdate latest = result;
            main.post(() -> {
                if (destroyed) return;
                checkingRelease = false;
                release = latest;
                if (latest == null) releaseStatus = "Не удалось проверить обновления. Попробуйте ещё раз.";
                else if (latest.newer) releaseStatus = "Доступно обновление " + latest.tag + ". APK можно скачать на GitHub.";
                else releaseStatus = "Установлена актуальная версия.";
                showReleaseStatus();
            });
        });
    }

    private void showReleaseStatus() {
        if (checkReleaseButton == null) return;
        checkReleaseButton.setEnabled(!checkingRelease);
        checkReleaseButton.setAlpha(checkingRelease ? .6f : 1f);
        setText(releaseStatusView, releaseStatus == null ? "" : releaseStatus);
        releaseStatusView.setVisibility(releaseStatus == null ? View.GONE : View.VISIBLE);
        openReleaseButton.setVisibility(release != null && release.newer ? View.VISIBLE : View.GONE);
    }

    private void openRelease() {
        if (release == null || !release.newer) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(release.url)));
        } catch (ActivityNotFoundException noBrowser) {
            releaseStatus = "На устройстве нет приложения для открытия ссылки GitHub.";
            showReleaseStatus();
        }
    }

    private void chooseMainGroup() {
        if (!knownGroups.isEmpty()) {
            chooseGroup(new ArrayList<>(knownGroups), selectedGroup);
            return;
        }
        EditText input = new EditText(ui.dialogContext(dialogTheme()));
        input.setSingleLine(true);
        input.setHint("Например, 21/2026");
        input.setTextColor(ui.ink);
        input.setHintTextColor(ui.muted);
        input.setText(selectedGroup);
        LinearLayout body = column();
        body.setPadding(ui.dp(18), 0, ui.dp(18), 0);
        body.addView(input);
        AlertDialog dialog = new AlertDialog.Builder(ui.dialogContext(dialogTheme())).setTitle("Основная группа")
                .setView(body).setNegativeButton("Отмена", null)
                .setNeutralButton("Автовыбор", (window, which) -> setGroup(null))
                .setPositiveButton("Сохранить", null).create();
        showDialog(dialog);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String group = input.getText().toString().replaceAll("\\s+", "")
                    .toLowerCase(Locale.ROOT).replace('a', 'а');
            if (!group.matches("[0-9]{2,3}[а-яёa-z]?/20[0-9]{2}")) {
                input.setError("Введите группу в формате 21/2026");
                return;
            }
            dialog.dismiss();
            setGroup(group);
        });
    }

    private void choosePalette() {
        ScrollView options = new ScrollView(this);
        LinearLayout list = column();
        list.setPadding(ui.dp(15), 0, ui.dp(15), ui.dp(8));
        options.addView(list);
        AlertDialog dialog = new AlertDialog.Builder(ui.dialogContext(dialogTheme())).setTitle("Цветовая палитра")
                .setView(options).setNegativeButton("Отмена", null).create();
        for (int i = 0; i < ScheduleUi.PALETTES.length; i++) {
            int option = i;
            addWithTop(list, settingRow(ScheduleUi.PALETTES[i], settings.palette() == i,
                    ScheduleUi.SWATCHES[i], () -> {
                        dialog.dismiss();
                        changeNumber(NumberOption.PALETTE, option, true);
                    }), 5);
        }
        showDialog(dialog);
    }

    private View addSetting(LinearLayout box, String label, String value, Runnable action) {
        String text = value == null ? label : label + "\n" + value;
        View row = settingRow(text, false, 0, action);
        if (changingStorage && settingsPage == 4) row.setEnabled(false);
        addWithTop(box, row, box.getChildCount() == 0 ? 0 : spacing(7));
        return row;
    }

    private void addToggle(LinearLayout box, String label, Toggle option) {
        Switch toggle = new Switch(this);
        toggle.setText(label);
        toggle.setTextColor(ui.ink);
        toggle.setTextSize(15 * settings.textScale() / 100f);
        toggle.setMinHeight(ui.dp(51));
        toggle.setSwitchPadding(ui.dp(12));
        toggle.setPadding(ui.dp(13), ui.dp(6), ui.dp(13), ui.dp(6));
        toggle.setBackground(ui.rounded(ui.surface, 15, ui.stroke));
        toggle.setThumbTintList(new android.content.res.ColorStateList(
                new int[][] {new int[] {android.R.attr.state_checked}, new int[0]},
                new int[] {ui.accent, ui.muted}));
        toggle.setTrackTintList(new android.content.res.ColorStateList(
                new int[][] {new int[] {android.R.attr.state_checked}, new int[0]},
                new int[] {ui.tint, ui.stroke}));
        toggle.setChecked(settings.get(option));
        toggle.setOnCheckedChangeListener((button, checked) -> {
            settings.set(option, checked);
            if (option == Toggle.REFRESH_BUTTON) dirtyTabs[SCHEDULE] = true;
            if (option == Toggle.GLASS || option == Toggle.COMPACT) {
                rebuildShell(Motion.TOGGLE);
            } else if (ui.duration(145) == 0) {
                toggle.post(toggle::jumpDrawablesToCurrentState);
            }
            if (option == Toggle.BACKGROUND || option == Toggle.WIFI_ONLY
                    || option == Toggle.NOTIFY_CHANGES || option == Toggle.NOTIFY_LESSONS) {
                ScheduleBackground.configure(this);
                updateNetwork();
            }
            if (option == Toggle.NOTIFY_LESSONS) rebuildReminders();
            if (checked && (option == Toggle.NOTIFY_CHANGES || option == Toggle.NOTIFY_LESSONS)) {
                ScheduleBackground.requestPermission(this);
            }
        });
        addWithTop(box, toggle, box.getChildCount() == 0 ? 0 : spacing(7));
    }

    private void addNumberPicker(LinearLayout box, String label, NumberOption option, String unit, int... values) {
        int value = settings.get(option);
        String[] display = new String[values.length];
        int current = -1;
        for (int i = 0; i < values.length; i++) {
            display[i] = option == NumberOption.SPEED && values[i] == 0 ? "Выключены" : values[i] + unit;
            if (values[i] == value) current = i;
        }
        int checked = current;
        String summary = checked < 0 ? value + unit : display[checked];
        addSetting(box, label, summary, () -> chooseOption(label, display, checked, index ->
                changeNumber(option, values[index], option == NumberOption.SPEED || option == NumberOption.TEXT)));
    }

    private void chooseOption(String label, String[] choices, int current, IntConsumer select) {
        showDialog(new AlertDialog.Builder(ui.dialogContext(dialogTheme())).setTitle(label)
                .setSingleChoiceItems(choices, current, (dialog, option) -> {
                    dialog.dismiss();
                    select.accept(option);
                }).setNegativeButton("Отмена", null).create());
    }

    private void changeNumber(NumberOption option, int value, boolean restyle) {
        settings.set(option, value);
        if (restyle) rebuildShell(Motion.SETTINGS);
        else {
            rememberScroll();
            render(Motion.SETTINGS);
        }
        if (option == NumberOption.PERIOD) ScheduleBackground.configure(this);
        if (option == NumberOption.REMINDER) rebuildReminders();
    }

    private void rebuildShell(Motion motion) {
        rememberScroll();
        makeShell();
        render(motion);
    }

    private void markHeading(View heading) {
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
    }

    private View settingRow(String text, boolean selected, int swatch, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(ui.dp(49));
        row.setPadding(ui.dp(13), ui.dp(5), ui.dp(12), ui.dp(5));
        row.setBackground(ui.clickable(selected ? ui.tint : ui.surface, LiquidMotion.SETTINGS_ROW_RADIUS_DP, ui.stroke));
        row.setFocusable(true);
        row.setSelected(selected);
        row.setOnClickListener(v -> action.run());
        if (swatch != 0) {
            View circle = new View(this);
            circle.setBackground(ui.rounded(swatch, 20, ui.stroke));
            row.addView(circle, squareParams(ui.dp(25), 0, 11));
        }
        row.addView(ui.text(text, 15, selected ? ui.accent : ui.ink, selected),
                new LinearLayout.LayoutParams(0, -2, 1));
        if (selected) row.addView(new Icon(ui, Icon.CHECK, ui.accent), squareParams(ui.dp(23), 0, 0));
        return row;
    }

    private int navClearance() {
        if (navigation.getVisibility() != View.VISIBLE) return 0;
        return Math.max(ui.dp(NAV_CLEARANCE_DP), navigation.getHeight() + ui.dp(17));
    }

    private void updateNavClearance() {
        int clearance = navClearance();
        for (ScrollView viewport : tabScrolls) {
            if (viewport != null && viewport.getPaddingBottom() != clearance) {
                viewport.setPadding(0, 0, 0, clearance);
            }
        }
        if (original != null) {
            LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) original.getLayoutParams();
            if (params.bottomMargin != clearance) {
                params.bottomMargin = clearance;
                original.setLayoutParams(params);
            }
        }
    }

    private LinearLayout scrolling(FrameLayout mount) {
        scroll = new ScrollView(this);
        scroll.setSmoothScrollingEnabled(true);
        scroll.setFillViewport(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.setPadding(0, 0, 0, navClearance());
        mount.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout page = column();
        page.setPadding(ui.dp(15), 0, ui.dp(15), ui.dp(10));
        scroll.addView(page, new ScrollView.LayoutParams(-1, -2));
        return page;
    }

    private LinearLayout notice(String title, String body) {
        LinearLayout note = column();
        note.setBackground(ui.rounded(ui.surface, 19, ui.stroke));
        note.setPadding(ui.dp(16), ui.dp(17), ui.dp(16), ui.dp(17));
        note.addView(ui.text(title, 16, ui.ink, true));
        TextView text = ui.text(body, 14, ui.muted, false);
        text.setLineSpacing(ui.dp(3), 1f);
        addWithTop(note, text, 7);
        return note;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private int spacing(int dp) {
        return settings.compact() ? Math.round(dp * .7f) : dp;
    }

    private void addWithTop(LinearLayout parent, View child, int top) {
        LinearLayout.LayoutParams item = new LinearLayout.LayoutParams(-1, -2);
        item.topMargin = ui.dp(top);
        parent.addView(child, item);
    }

    private LinearLayout.LayoutParams squareParams(int pixels, int before, int after) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(pixels, pixels);
        params.leftMargin = ui.dp(before);
        params.rightMargin = ui.dp(after);
        return params;
    }

    private void startRefresh(boolean manual) {
        if (refreshing || loadingCache || changingStorage) return;
        if (manual) {
            rememberScroll();
            if (refreshOverlay == null) {
                if (searchDialog != null) searchDialog.dismiss();
                searchDialog = null;
                refreshOverlay = new NeuralRefreshOverlay(ui, appSurface, () -> startRefresh(true),
                        this::cancelRefreshRequest, this::onRefreshOverlayClosed);
                root.addView(refreshOverlay, new FrameLayout.LayoutParams(-1, -1));
            }
            if (!refreshOverlay.start()) return;
        }
        networkProblem = ScheduleBackground.networkProblem(this);
        if (!ScheduleBackground.mayUseNetwork(this)) {
            if (manual) refreshOverlay.error(networkProblem == null
                    ? "Не удалось подключиться к сайту колледжа." : networkProblem);
            rerenderData();
            return;
        }

        RefreshRequest request = new RefreshRequest(manual);
        refreshRequest = request;
        refreshing = true;
        updateProblem = null;
        if (!manual) renderData();
        network.execute(() -> runRefresh(request));
    }

    private void runRefresh(RefreshRequest request) {
        ScheduleRepository.Update update = null;
        IOException failure = null;
        List<ScheduleRepository.Day> available = null;
        request.begin();
        try {
            update = ScheduleBackground.refresh(getApplicationContext(), repository, detail -> {},
                    days -> { if (!request.manual) onArchiveProgress(request, days); },
                    request::isAllowed, request.manual);
            available = update.days;
            if (request.isAllowed()) ScheduleBackground.onRefresh(getApplicationContext(), update);
        } catch (IOException interruptedOrFailed) {
            failure = interruptedOrFailed;
        } finally {
            request.end();
        }
        if (available == null) {
            try {
                available = repository.load();
            } catch (IOException ignored) {
                // Keep the last readable archive on disk errors.
            }
        }
        long checked = repository.lastChecked();
        long bytes = readArchiveSize();
        ScheduleRepository.Update result = update;
        IOException problem = failure;
        List<ScheduleRepository.Day> archive = available;
        main.post(() -> finishRefresh(request, result, problem, archive, checked, bytes));
    }

    private void finishRefresh(RefreshRequest request, ScheduleRepository.Update update, IOException failure,
                               List<ScheduleRepository.Day> archive, long checked, long bytes) {
        if (destroyed || refreshRequest != request) return;
        refreshRequest = null;
        refreshing = false;
        rememberScroll();
        lastChecked = checked;
        archiveSize = bytes;
        boolean changed = (archive != null && !sameArchive(archive))
                || (update != null && !update.changedDates.isEmpty());
        if (failure != null && !request.cancelled) {
            networkProblem = ScheduleBackground.networkProblem(this);
            updateProblem = describeRefreshFailure(failure);
            if ((archive != null && !archive.isEmpty()) || !days.isEmpty()) {
                updateProblem += " Показано сохранённое расписание.";
            }
        } else {
            updateProblem = request.cancelled || update == null || update.complete ? null : update.problem;
        }
        if (update != null) failedParsingKey = null;
        if (archive != null) {
            if (request.manual) keepTableWhileParsing(archive);
            applyDays(archive, request.manual);
        }
        if (request.manual) {
            animateNextCards = false;
            if (!request.cancelled && refreshOverlay != null) {
                if (failure != null || update == null || !update.complete) {
                    refreshOverlay.error(updateProblem == null ? "Не удалось завершить проверку." : updateProblem);
                } else {
                    refreshOverlay.complete(changed);
                }
            }
        }
        renderData(request.manual ? null : failure == null ? Motion.CONTENT : Motion.STATUS);
    }

    private void keepTableWhileParsing(List<ScheduleRepository.Day> archive) {
        ScheduleRepository.Day current = currentDay();
        if (current == null) return;
        String oldRevision = revision(current);
        ScheduleExtractor.Result currentTable = parsed.get(oldRevision);
        if (currentTable == null && oldRevision.equals(pendingRefreshRevision)) {
            currentTable = previousRefreshTable;
        }
        if (currentTable == null) return;
        for (ScheduleRepository.Day day : archive) {
            if (!day.date.equals(current.date)) continue;
            String incoming = revision(day);
            if (!incoming.equals(oldRevision) && !parsed.containsKey(incoming)) {
                previousRefreshTable = currentTable;
                pendingRefreshRevision = incoming;
            }
            return;
        }
    }

    private void cancelRefreshRequest() {
        if (refreshRequest != null && refreshRequest.manual) refreshRequest.cancel();
    }

    private void onRefreshOverlayClosed() {
        refreshOverlay = null;
        syncScheduleSearchDialog();
    }

    private void cancelManualRefresh() {
        if (refreshOverlay != null) refreshOverlay.closeImmediately();
        else cancelRefreshRequest();
    }

    private static final class RefreshRequest {
        final boolean manual;
        volatile boolean cancelled;
        private Thread worker;

        RefreshRequest(boolean manual) { this.manual = manual; }

        synchronized void begin() {
            worker = Thread.currentThread();
        }

        boolean isAllowed() {
            return !cancelled && !Thread.currentThread().isInterrupted();
        }

        synchronized void cancel() {
            cancelled = true;
            if (worker != null) worker.interrupt();
        }

        synchronized void end() {
            worker = null;
            // Keep the shared executor free to read any files already saved to the archive.
            if (cancelled) Thread.interrupted();
        }
    }

    private static String describeRefreshFailure(IOException failure) {
        if (failure instanceof java.net.UnknownHostException) return "Не удалось найти адрес сайта колледжа.";
        if (failure instanceof java.net.SocketTimeoutException) return "Сайт колледжа не ответил вовремя.";
        if (failure instanceof javax.net.ssl.SSLException) return "Не удалось установить защищённое соединение с сайтом.";
        String detail = failure.getLocalizedMessage();
        return detail == null || detail.isEmpty() ? "Не удалось завершить обновление." : detail;
    }

    private void onArchiveProgress(RefreshRequest request, List<ScheduleRepository.Day> available) {
        long bytes = readArchiveSize();
        main.post(() -> {
            if (destroyed || refreshRequest != request || request.cancelled) return;
            archiveSize = bytes;
            rememberScroll();
            applyDays(available);
            renderStorage(null);
        });
    }

    private void updateNetwork() {
        if (!visible || destroyed) return;
        String next = ScheduleBackground.networkProblem(this);
        if (java.util.Objects.equals(networkProblem, next)) return;
        networkProblem = next;
        rerenderData();
    }

    private long readArchiveSize() {
        try {
            return repository.archiveSize();
        } catch (IOException ignored) {
            return 0;
        }
    }

    private void reloadArchive() {
        network.execute(() -> {
            try {
                List<ScheduleRepository.Day> available = repository.load();
                long checked = repository.lastChecked();
                long bytes = readArchiveSize();
                runOnUiThread(() -> {
                    if (destroyed || refreshing || changingStorage) return;
                    boolean needsRender = !sameArchive(available) || bytes != archiveSize || checked != lastChecked;
                    lastChecked = checked;
                    archiveSize = bytes;
                    if (needsRender) {
                        rememberScroll();
                        applyDays(available);
                        renderStorage(null);
                    }
                });
            } catch (IOException ignored) {
                // Keep the most recent readable archive.
            }
        });
    }

    @FunctionalInterface
    private interface StorageAction {
        void run() throws IOException;
    }

    private void changeStorage(StorageAction action, String success, boolean archiveChanged) {
        if (changingStorage) return;
        changingStorage = true;
        rememberScroll();
        storageMessage = "Обрабатываем локальные файлы…";
        renderStorage(Motion.DELETE);
        network.execute(() -> {
            String result;
            try {
                action.run();
                result = success;
            } catch (IOException failure) {
                result = "Операция завершилась с ошибкой. Проверьте архив и повторите.";
            }
            List<ScheduleRepository.Day> available = null;
            try {
                available = repository.load();
            } catch (IOException failure) {
                result = "Не удалось прочитать локальный архив.";
            }
            List<ScheduleRepository.Day> updated = available;
            String detail = result;
            long bytes = readArchiveSize();
            runOnUiThread(() -> {
                if (destroyed) return;
                changingStorage = false;
                archiveSize = bytes;
                storageMessage = detail;
                if (updated != null) applyDays(updated);
                rememberScroll();
                renderStorage(Motion.DELETE);
            });
            if (archiveChanged) ScheduleBackground.queueReminderRebuild(getApplicationContext());
        });
    }

    private void clearTemporaryCache() throws IOException {
        repository.clearTemporaryCache();
        extractor.clearTemporaryCache();
    }

    private void renderStorage(Motion motion) {
        if (settingsPage == 4) dirtyTabs[SETTINGS] = true;
        if (tab == SETTINGS && settingsPage == 4) render(motion);
        renderData(motion);
    }

    private void rebuildReminders() {
        ScheduleBackground.queueReminderRebuild(this);
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == ScheduleBackground.NOTIFICATION_PERMISSION_REQUEST) {
            ScheduleBackground.configure(this);
            rebuildReminders();
        }
    }

    private final class GestureContent extends FrameLayout {
        private final int slop = ViewConfiguration.get(MainActivity.this).getScaledTouchSlop();
        private float startX;
        private float startY;
        private boolean canPage;
        private boolean canPull;
        private boolean swipingTab;
        private boolean pulling;

        GestureContent() {
            super(MainActivity.this);
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    beginGesture(event);
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (detectGesture(event)) return true;
                    break;
                case MotionEvent.ACTION_POINTER_DOWN:
                case MotionEvent.ACTION_CANCEL:
                case MotionEvent.ACTION_UP:
                    cancelGesture();
                    break;
                default:
                    break;
            }
            return tabAnimation != null || settingsTransform.isRunning();
        }

        // Tab buttons and the Refresh button provide accessible alternatives to the gestures.
        @android.annotation.SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent event) {
            float dx = event.getRawX() - startX;
            float dy = event.getRawY() - startY;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    return canPage || canPull || tabAnimation != null || settingsTransform.isRunning();
                case MotionEvent.ACTION_MOVE:
                    detectGesture(event);
                    if (pulling && !refreshing) moveAppSurface(dy);
                    break;
                case MotionEvent.ACTION_UP:
                    boolean refresh = pulling && dy >= ui.dp(68) && Math.abs(dx) < dy;
                    int direction = dx < 0 ? 1 : -1;
                    if (getLayoutDirection() == View.LAYOUT_DIRECTION_RTL) direction = -direction;
                    int next = tab + direction;
                    boolean changeTab = swipingTab && Math.abs(dx) >= ui.dp(64)
                            && Math.abs(dx) > Math.abs(dy) && next >= SCHEDULE && next <= SETTINGS;
                    cancelGesture();
                    if (refresh) startRefresh(true);
                    if (changeTab) switchTab(next);
                    break;
                case MotionEvent.ACTION_POINTER_DOWN:
                case MotionEvent.ACTION_CANCEL:
                    cancelGesture();
                    break;
                default:
                    break;
            }
            return true;
        }

        private void beginGesture(MotionEvent event) {
            cancelGesture();
            startX = event.getRawX();
            startY = event.getRawY();
            canPage = tabAnimation == null && !settingsTransform.isRunning()
                    && (tab != SCHEDULE || originalFormat == null);
            canPull = canPage && tab == SCHEDULE && scroll != null && !scroll.canScrollVertically(-1)
                    && !refreshing && !loadingCache && !changingStorage;
        }

        private boolean detectGesture(MotionEvent event) {
            if (pulling || swipingTab) return true;
            float dx = Math.abs(event.getRawX() - startX);
            float dy = event.getRawY() - startY;
            if (dx > slop && dx > 1.2f * Math.abs(dy)) {
                swipingTab = canPage;
                canPull = false;
            } else if (Math.abs(dy) > slop && Math.abs(dy) > 1.2f * dx) {
                pulling = canPull && dy > 0;
                canPage = false;
                canPull = false;
                if (pulling) moveAppSurface(dy);
            }
            return pulling || swipingTab;
        }

        void cancelGesture() {
            if (pulling) {
                long duration = ui.duration(180);
                View surface = appSurface;
                if (duration == 0) surface.setTranslationY(0);
                else surface.animate().translationY(0).setDuration(duration)
                        .setInterpolator(ScheduleUi.EASE).start();
            }
            canPage = false;
            canPull = false;
            swipingTab = false;
            pulling = false;
        }

        private void moveAppSurface(float distance) {
            appSurface.animate().cancel();
            float offset = Math.min(ui.dp(40), Math.max(0, distance - slop) * .48f);
            appSurface.setTranslationY(offset);
        }
    }

    private void syncScheduleSearchDialog() {
        String detail = null;
        if (visible && !destroyed && refreshOverlay == null && !refreshing
                && tab == SCHEDULE && originalFormat == null) {
            ScheduleRepository.Day day = currentDay();
            if (loadingCache) detail = "Читаем локальный архив…";
            else if (day != null && !revision(day).equals(pendingRefreshRevision)
                    && pendingParsing.contains(revision(day))) {
                detail = "Обрабатываем сохранённое расписание…";
            }
        }

        if (detail == null) {
            if (searchDialog != null) searchDialog.dismiss();
            searchDialog = null;
        } else if (searchDialog == null) {
            searchDialog = new ScheduleSearchDialog(ui, dialogTheme(), root, appSurface, detail);
        } else {
            searchDialog.setDetail(detail);
        }
    }

    private void rerenderData() {
        rememberScroll();
        renderData();
    }

    private void renderData() {
        renderData(null);
    }

    private void renderData(Motion motion) {
        ScheduleRepository.Day day = currentDay();
        boolean keepOriginal = original != null && originalFormat != null && day != null
                && ("PDF".equals(originalFormat) ? day.pdf != null : day.png != null);
        if (!keepOriginal) dirtyTabs[SCHEDULE] = true;
        dirtyTabs[ARCHIVE] = true;
        if (tab != SETTINGS && dirtyTabs[tab]) render(motion);
        else syncScheduleSearchDialog();
    }

    private boolean sameArchive(List<ScheduleRepository.Day> newDays) {
        if (newDays.size() != days.size()) return false;
        for (int i = 0; i < days.size(); i++) {
            if (!revision(newDays.get(i)).equals(revision(days.get(i)))) return false;
        }
        return true;
    }

    private void applyDays(List<ScheduleRepository.Day> available) {
        applyDays(available, false);
    }

    private void applyDays(List<ScheduleRepository.Day> available, boolean keepDate) {
        days = available;
        if (currentDay() == null || (!keepDate && !pickedDate && originalFormat == null)) {
            LocalDate today = LocalDate.now(COLLEGE_ZONE);
            LocalDate closest = null;
            LocalDate latest = null;
            for (ScheduleRepository.Day day : days) {
                if (latest == null || day.date.isAfter(latest)) latest = day.date;
                if (!day.date.isBefore(today) && (closest == null || day.date.isBefore(closest))) closest = day.date;
            }
            LocalDate preferred = closest == null ? latest : closest;
            if (!java.util.Objects.equals(preferred, selectedDay)) {
                if (selectedDay != null) scrollPositions[SCHEDULE] = 0;
                animateNextCards = true;
                selectedDay = preferred;
                originalFormat = null;
                originalViewport = null;
                originalPage = 0;
                pickedDate = false;
                settings.setSelectedDate(null);
            }
        }
        loadTable();
    }

    private void openDay(LocalDate date) {
        boolean changedDate = !date.equals(selectedDay);
        selectedDay = date;
        pickedDate = true;
        settings.setSelectedDate(date.toString());
        if (tab == SCHEDULE && !changedDate) return;
        if (changedDate) animateNextCards = true;
        originalFormat = null;
        originalPage = 0;
        originalViewport = null;
        loadTable();
        if (tab == SCHEDULE) {
            rememberScroll();
            render(Motion.DATE);
        } else {
            dirtyTabs[SCHEDULE] = true;
            showTab(SCHEDULE, Motion.DATE);
        }
    }

    private ScheduleRepository.Day currentDay() {
        for (ScheduleRepository.Day day : days) {
            if (day.date.equals(selectedDay)) return day;
        }
        return null;
    }

    private String resolvedGroup(ScheduleExtractor.Result data) {
        return selectedGroup == null ? LessonTimeline.defaultGroup(data.groups.keySet()) : selectedGroup;
    }

    private void loadTable() {
        ScheduleRepository.Day day = currentDay();
        if (day == null) return;
        String key = revision(day);
        if (key.equals(failedParsingKey) || parsed.containsKey(key) || !pendingParsing.add(key)) return;
        parsing.execute(() -> {
            ScheduleExtractor.Result result;
            try {
                result = extractor.extract(day.pdf, day.png, day.preferPng);
            } catch (Exception failure) {
                result = null;
            }
            ScheduleExtractor.Result ready = result;
            runOnUiThread(() -> {
                if (destroyed) return;
                pendingParsing.remove(key);
                if (key.equals(pendingRefreshRevision)) {
                    pendingRefreshRevision = null;
                    previousRefreshTable = null;
                }
                if (ready == null) {
                    failedParsingKey = key;
                } else {
                    knownGroups.addAll(ready.groups.keySet());
                    parsed.put(key, ready);
                    if (parsed.size() > 25) parsed.remove(parsed.keySet().iterator().next());
                }
                ScheduleRepository.Day current = currentDay();
                if (current != null && key.equals(revision(current)) && original == null) {
                    if (tab == SCHEDULE) rerenderData();
                    else dirtyTabs[SCHEDULE] = true;
                }
            });
        });
    }

    private static String revision(ScheduleRepository.Day day) {
        return day.date + ":" + day.pdfRevision + ":" + day.pngRevision + ":" + day.preferPng;
    }

}
