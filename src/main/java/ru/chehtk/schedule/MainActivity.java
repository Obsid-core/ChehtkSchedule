package ru.chehtk.schedule;

import android.animation.ValueAnimator;
import android.app.Activity;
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
    private static final DateTimeFormatter CLOCK_TIME = DateTimeFormatter.ofPattern("HH:mm", RUSSIAN);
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

    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<LessonCard> lessonCards = new ArrayList<>();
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
    private LinearLayout scheduleUpdateStatus;
    private BentoBottomSheet activeSheet;
    private BentoBottomSheet settingsPanel;
    private boolean scheduleGroupExpanded;
    private int scheduleGroupScroll;
    private String expandedLessonKey;
    private View pullIndicator;
    private boolean keyboardVisible;
    private final boolean[] dockHidden = new boolean[3];
    private int scrollDistance;
    private int dateDirection;
    private boolean showCompleted;
    private LinearLayout completedCards;
    private TextView completedSummary;
    private View timer;
    private TextView timerCaption;
    private TextView timerDetail;
    private LocalDate archiveOriginalDate;
    private final int[] archivePosition = new int[2];
    private android.widget.ListView archiveList;
    private int scheduleCollapseOffset;
    private android.widget.HorizontalScrollView weekViewport;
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
    private boolean loadingCache = true;
    private boolean destroyed;
    private long lastChecked;
    private String updateProblem;
    private String refreshSummary;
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
    private DynamicDock navigation;
    private ScrollView scroll;
    private boolean scrollHasData;
    private ScheduleOriginalView original;
    private ValueAnimator tabAnimation;
    private View slidingOut;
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
            showCompleted = state.getBoolean("showCompleted");
            scheduleGroupExpanded = state.getBoolean("scheduleGroupExpanded");
            scheduleGroupScroll = state.getInt("scheduleGroupScroll");
            expandedLessonKey = state.getString("expandedLessonKey");
            String archiveDate = state.getString("archiveOriginalDate");
            if (archiveDate != null) archiveOriginalDate = LocalDate.parse(archiveDate);
            int[] savedArchive = state.getIntArray("archivePosition");
            if (savedArchive != null) System.arraycopy(savedArchive, 0, archivePosition, 0, archivePosition.length);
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
        if (tab == SETTINGS && settingsPage >= 0) openSettingsPage(settingsPage);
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
        state.putBoolean("showCompleted", showCompleted);
        state.putBoolean("scheduleGroupExpanded", scheduleGroupExpanded);
        state.putInt("scheduleGroupScroll", scheduleGroupScroll);
        state.putString("expandedLessonKey", expandedLessonKey);
        state.putIntArray("archivePosition", archivePosition.clone());
        if (archiveOriginalDate != null) state.putString("archiveOriginalDate", archiveOriginalDate.toString());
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
        if (tab == SCHEDULE && skeletonPulse != null) skeletonPulse.start();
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
        if (skeletonPulse != null) skeletonPulse.cancel();
        cancelManualRefresh();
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
        int section = settingsPage;
        makeShell();
        render(null);
        if (tab == SETTINGS && section >= 0) openSettingsPage(section);
    }

    @Override protected void onDestroy() {
        destroyed = true;
        closeSheetNow();
        cancelManualRefresh();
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
        } else if (activeSheet != null) {
            activeSheet.dismiss();
        } else if (isShowingOriginal()) {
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
            closeSheetNow();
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
                settings.compact(), settings.animationScale(), true);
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
            if (this.keyboardVisible != keyboardVisible) {
                this.keyboardVisible = keyboardVisible;
                updateDock(true);
            }
            return insets;
        });
        content = new GestureContent();
        shell.addView(content, new FrameLayout.LayoutParams(-1, -1));
        navigation = new DynamicDock(ui, content, tab, this::switchTab);
        FrameLayout.LayoutParams navParams = new FrameLayout.LayoutParams(-1, ui.dp(Bento.dockHeight(ui)), Gravity.BOTTOM);
        navParams.setMargins(ui.dp(Bento.L), 0, ui.dp(Bento.L), ui.dp(Bento.M));
        shell.addView(navigation, navParams);
        pullIndicator = Bento.dot(ui, ui.accent, 8);
        pullIndicator.setVisibility(View.GONE);
        FrameLayout.LayoutParams indicator = new FrameLayout.LayoutParams(ui.dp(8), ui.dp(8),
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        indicator.topMargin = ui.dp(Bento.S);
        shell.addView(pullIndicator, indicator);
        keyboardVisible = false;
        updateDock(true);
        root.addView(shell, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        shell.requestApplyInsets();
    }

    private void switchTab(int nextTab) {
        if (tab == nextTab) {
            if (isShowingOriginal()) {
                leaveOriginal();
            } else {
                if (scroll != null) scroll.smoothScrollTo(0, 0);
                if (tab == ARCHIVE && archiveList != null) archiveList.setSelection(0);
                dockHidden[tab] = false;
                updateDock(false);
            }
            return;
        }
        haptic(navigation, 0);
        showTab(nextTab, null);
    }

    private void showTab(int nextTab, Motion motion) {
        rememberScroll();
        if (nextTab != SCHEDULE && refreshOverlay != null) cancelManualRefresh();
        if (skeletonPulse != null) skeletonPulse.cancel();
        if (isShowingOriginal()) {
            rememberOriginal();
            if (original != null) original.close();
            original = null;
            dirtyTabs[tab] = true;
        }
        int previous = tab;
        View outgoing = screens[previous];
        tab = nextTab;
        scrollDistance = 0;
        if (dirtyTabs[tab]) render(motion);
        scroll = tabScrolls[tab];
        scrollHasData = tabHasData[tab];
        navigation.select(tab);
        updateDock(false);
        if (tab == SCHEDULE && skeletonPulse != null && visible) skeletonPulse.start();
        if (tab == SCHEDULE) updateClock();
        if (previous != tab) animateTabs(outgoing);
    }

    private void animateTabs(View outgoing) {
        View incoming = screens[tab];
        ValueAnimator running = tabAnimation;
        tabAnimation = null;
        if (running != null) running.cancel();
        long duration = ui.duration(Bento.TRANSITION);
        if (outgoing == null || incoming == null || duration == 0) {
            finishTabTransition();
            return;
        }
        for (View screen : screens) {
            if (screen != null && screen != incoming && screen != outgoing) {
                MotionBlur.clear(screen);
                screen.setVisibility(View.GONE);
            }
        }
        float from = slidingOut == incoming ? incoming.getAlpha() : 0f;
        float oldFrom = outgoing.getAlpha();
        incoming.setAlpha(from);
        incoming.setVisibility(View.VISIBLE);
        outgoing.setVisibility(View.VISIBLE);
        incoming.bringToFront();
        outgoing.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        incoming.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        slidingOut = outgoing;
        tabAnimation = ValueAnimator.ofFloat(0f, 1f);
        tabAnimation.setInterpolator(ScheduleUi.EASE);
        tabAnimation.setDuration(duration);
        tabAnimation.addUpdateListener(animation -> {
            float progress = (float) animation.getAnimatedValue();
            float alpha = from + (1f - from) * progress;
            float scale = .97f + .03f * alpha;
            incoming.setAlpha(alpha);
            incoming.setScaleX(scale);
            incoming.setScaleY(scale);
            outgoing.setAlpha(oldFrom * (1f - progress));
            float blur = .60f * (float) Math.sin(Math.PI * animation.getAnimatedFraction());
            MotionBlur.apply(incoming, blur, false);
            MotionBlur.apply(outgoing, blur, false);
        });
        tabAnimation.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                if (tabAnimation == animation) finishTabTransition();
            }
        });
        tabAnimation.start();
    }

    private void finishTabTransition() {
        ValueAnimator running = tabAnimation;
        tabAnimation = null;
        slidingOut = null;
        if (running != null) running.cancel();
        for (int i = 0; i < screens.length; i++) {
            if (screens[i] == null) continue;
            MotionBlur.clear(screens[i]);
            screens[i].setAlpha(1f);
            screens[i].setScaleX(1f);
            screens[i].setScaleY(1f);
            screens[i].setVisibility(i == tab ? View.VISIBLE : View.GONE);
            screens[i].setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        }
        navigation.invalidateBackdrop();
    }

    private void rememberScroll() {
        if (scroll != null && scrollHasData && scroll.isLaidOut()) {
            scrollPositions[tab] = scroll.getScrollY();
        }
        if (tab == ARCHIVE && archiveList != null && archiveList.getChildCount() > 0) {
            archivePosition[0] = archiveList.getFirstVisiblePosition();
            archivePosition[1] = archiveList.getChildAt(0).getTop() - archiveList.getPaddingTop();
        }
        if (settingsPage >= 0 && activeSheet != null) settingsPageScroll = activeSheet.scroll.getScrollY();
    }

    private void rememberOriginal() {
        if (original != null) {
            originalPage = original.currentPage();
            originalViewport = original.viewport();
        }
    }

    private void render(Motion motion) {
        boolean changeLessons = tab == SCHEDULE && (motion == Motion.DATE || motion == Motion.GROUP);
        if (tab == SCHEDULE) {
            if (skeletonPulse != null) skeletonPulse.cancel();
            skeletonPulse = null;
            lessonCards.clear();
            breakRows.clear();
            placedFinishedBreaks = 0;
            timeline = Collections.emptyList();
            cardDate = null;
            dayStatus = null;
            countdown = null;
            timer = null;
            completedCards = null;
        } else if (tab == ARCHIVE) {
            archiveList = null;
        }
        scroll = null;
        scrollHasData = false;
        LinearLayout screen = screens[tab];
        if (screen == null) {
            screen = column();
            screens[tab] = screen;
            content.addView(screen, new FrameLayout.LayoutParams(-1, -1));
        } else {
            if (original != null && original.getParent() == screen) {
                original.close();
                original = null;
            }
            screen.removeAllViews();
        }
        screen.setVisibility(View.VISIBLE);
        dirtyTabs[tab] = false;
        ScheduleRepository.Day day = currentDay();
        if (isShowingOriginal()) {
            ScheduleRepository.Day document = tab == ARCHIVE ? findDay(archiveOriginalDate) : day;
            File source = document == null ? null : "PDF".equals(originalFormat) ? document.pdf : document.png;
            if (source != null) addOriginal(screen, document, source);
            else if (!loadingCache) {
                originalFormat = null;
                archiveOriginalDate = null;
            }
        }
        if (!isShowingOriginal() || (original == null && loadingCache)) {
            if (tab == SCHEDULE) addSchedule(screen, day);
            else if (tab == ARCHIVE) addArchive(screen);
            else addSettings(screen);
            if (scroll != null) {
                ScrollView destination = scroll;
                int offset = scrollPositions[tab];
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
        if (changeLessons && motion == Motion.DATE && dateDirection != 0 && ui.duration(Bento.TRANSITION) > 0) {
            View page = screen.getChildAt(0);
            page.setTranslationX(ui.dp(24) * dateDirection);
            page.setAlpha(.35f);
            page.animate().translationX(0).alpha(1f).setDuration(ui.duration(Bento.TRANSITION))
                    .setInterpolator(ScheduleUi.EASE)
                    .setUpdateListener(animation -> MotionBlur.apply(page, (float) Math.sin(
                            Math.PI * animation.getAnimatedFraction()), true))
                    .withEndAction(() -> MotionBlur.clear(page)).start();
        }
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
        screen.addView(header, new LinearLayout.LayoutParams(-1, -2));
    }

    private FrameLayout iconButton(int type, String description, Runnable click) {
        FrameLayout button = new FrameLayout(this);
        button.setMinimumWidth(ui.dp(Bento.TARGET));
        button.setContentDescription(description);
        Bento.action(ui, button, Color.TRANSPARENT, click);
        Icon icon = new Icon(ui, type, ui.accent);
        FrameLayout.LayoutParams iconParams = new FrameLayout.LayoutParams(ui.dp(24), ui.dp(24), Gravity.CENTER);
        button.addView(icon, iconParams);
        return button;
    }

    private void addSchedule(LinearLayout screen, ScheduleRepository.Day day) {
        FrameLayout mount = mount(screen);
        LinearLayout page = scrolling(mount);
        addPageTitle(page, "Расписание");
        LocalDate date = selectedDay == null ? LocalDate.now(COLLEGE_ZONE) : selectedDay;
        ScheduleExtractor.Result table = day == null ? null : parsed.get(revision(day));
        if (table == null && day != null && revision(day).equals(pendingRefreshRevision)) table = previousRefreshTable;
        String group = table == null ? selectedGroup : resolvedGroup(table);
        List<ScheduleExtractor.Lesson> rows = table == null || group == null ? null : table.groups.get(group);
        Long count = rows == null || (rows.isEmpty() && table.warning != null) ? null
                : rows.stream().filter(lesson -> !lesson.merged).count();

        addWithTop(page, scheduleControls(date, table, group, count), Bento.XL);
        addWithTop(page, weekStrip(date, group), Bento.M);
        LinearLayout status = column();
        scheduleUpdateStatus = status;
        updateStatus();
        addWithTop(page, status, Bento.M);
        attachCollapsingHeader(mount, page, status, date, group);
        if (day == null) {
            if (loadingCache || refreshing) {
                addWithTop(page, skeleton(), Bento.XXL);
            } else {
                LinearLayout state = notice("Расписание недоступно", networkProblem != null ? networkProblem
                        : "За выбранную дату нет загруженного расписания.");
                if (updateProblem != null || networkProblem != null || days.isEmpty()) {
                    addWithTop(state, ui.button("Повторить", false, () -> startRefresh(true)), Bento.S);
                }
                addWithTop(page, state, Bento.XXL);
            }
            return;
        }

        if (count != null && count > 0) addWithTop(page, timerCard(), Bento.XXL);
        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = ui.text("Занятия", 18, ui.ink, true);
        markHeading(title);
        heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        heading.addView(iconButton(Icon.DOCUMENT, "Открыть оригинал расписания",
                () -> openOriginal(day, day.pdf != null ? "PDF" : "PNG", false)));
        addWithTop(page, heading, Bento.L);

        if (table == null) {
            boolean failed = revision(day).equals(failedParsingKey);
            addWithTop(page, failed ? notice("Таблицу не удалось прочитать", "Откройте оригинал расписания.")
                    : skeleton(), Bento.M);
            return;
        }
        scrollHasData = true;
        if (table.warning != null) addWithTop(page, ui.text(table.warning, 14, ui.warning, false), Bento.S);
        if (table.groups.isEmpty()) {
            addWithTop(page, notice("Таблицу не удалось прочитать", "Откройте оригинал расписания."), Bento.M);
        } else if (rows == null) {
            addWithTop(page, notice("Группа " + group + " не найдена",
                    "Выберите другую группу или сверьтесь с оригиналом расписания."), Bento.M);
        } else {
            if (count != null && count == 0) {
                addWithTop(page, notice("Свободный день", "На выбранную дату занятий нет"), Bento.M);
            }
            if (!rows.isEmpty()) showCards(page, date, group, rows);
        }
    }

    private View scheduleControls(LocalDate date, ScheduleExtractor.Result table, String group, Long count) {
        View dateCard = new HeaderMetric(ui, capitalize(WEEKDAY.format(date)),
                Integer.toString(date.getDayOfMonth()),
                capitalize(date.format(DateTimeFormatter.ofPattern("LLLL yyyy", RUSSIAN))));
        Bento.action(ui, dateCard, ui.surface, this::chooseDate);
        dateCard.setContentDescription("Выбор даты, " + FULL_DATE.format(date));

        List<String> options = table != null && !table.groups.isEmpty()
                ? new ArrayList<>(table.groups.keySet()) : new ArrayList<>(knownGroups);
        LinearLayout groups = groupCard("Группа", group, options, false);
        View counter = new HeaderMetric(ui, "Занятия", count == null ? "—" : count.toString(), null);
        if (Bento.stack(ui, 305)) {
            LinearLayout side = column();
            side.addView(groups);
            addWithTop(side, counter, Bento.M);
            return Bento.pair(ui, dateCard, side, true);
        }
        return new ScheduleHeaderGrid(ui, dateCard, groups, counter);
    }

    private View weekStrip(LocalDate date, String group) {
        LinearLayout card = Bento.card(ui, false);
        card.setPadding(ui.dp(Bento.S), ui.dp(Bento.XS), ui.dp(Bento.S), ui.dp(Bento.XS));
        LocalDate monday = date.minusDays(date.getDayOfWeek().getValue() - 1L);
        weekViewport = new android.widget.HorizontalScrollView(this);
        weekViewport.setHorizontalScrollBarEnabled(false);
        weekViewport.setFillViewport(true);
        LinearLayout row = calendarRow(monday, date, group, null, this::openDay);
        weekViewport.addView(row, new android.widget.HorizontalScrollView.LayoutParams(-1, -2));
        card.addView(weekViewport);
        android.widget.HorizontalScrollView viewport = weekViewport;
        int index = date.getDayOfWeek().getValue() - 1;
        viewport.post(() -> viewport.scrollTo(Math.max(0,
                row.getChildAt(index).getRight() - viewport.getWidth()), 0));
        LocalDate today = LocalDate.now(COLLEGE_ZONE);
        if (!today.equals(date)) {
            addWithTop(card, ui.button("Сегодня", false, () -> openDay(today)), Bento.XS);
        }
        return card;
    }

    private LinearLayout calendarRow(LocalDate first, LocalDate selected, String group, java.time.YearMonth month,
                                     java.util.function.Consumer<LocalDate> click) {
        LinearLayout row = new LinearLayout(this);
        String[] names = {"Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс"};
        for (int i = 0; i < 7; i++) {
            LocalDate day = first.plusDays(i);
            boolean inMonth = month == null || java.time.YearMonth.from(day).equals(month);
            boolean current = day.equals(selected);
            boolean today = day.equals(LocalDate.now(COLLEGE_ZONE));
            boolean hasClasses = inMonth && knownLessons(day, group);
            boolean available = findDay(day) != null;
            int color = current ? ui.accent : inMonth ? ui.ink : ui.muted;
            LinearLayout cell = column();
            cell.setGravity(Gravity.CENTER);
            cell.setPadding(0, ui.dp(Bento.S), 0, ui.dp(Bento.S));
            cell.setMinimumHeight(ui.dp(Bento.TARGET));
            if (month == null) {
                TextView name = ui.text(names[i], 12, current ? ui.accent : ui.muted, false);
                name.setGravity(Gravity.CENTER);
                cell.addView(name);
            }
            TextView number = Bento.digits(ui, Integer.toString(day.getDayOfMonth()), 16, color);
            number.setGravity(Gravity.CENTER);
            cell.addView(number);
            View indicator = Bento.dot(ui, hasClasses ? current ? ui.accent : ui.breakInk
                    : today ? ui.muted : Color.TRANSPARENT, 4);
            addWithTopFixed(cell, indicator, Bento.XS, 4, 4);
            cell.setSelected(current);
            if (inMonth && (month == null || available || today || current)) {
                Bento.action(ui, cell, month == null ? ui.surface : ui.soft, () -> click.accept(day));
            } else {
                cell.setEnabled(false);
                cell.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            }
            cell.setContentDescription(FULL_DATE.format(day) + (today ? ", сегодня" : "")
                    + (hasClasses ? ", есть занятия" : available ? ", есть документ" : ""));
            row.addView(cell, new LinearLayout.LayoutParams(ui.dp(Bento.TARGET), -2, 1));
        }
        return row;
    }

    private boolean knownLessons(LocalDate date, String group) {
        ScheduleRepository.Day day = findDay(date);
        ScheduleExtractor.Result table = day == null ? null : parsed.get(revision(day));
        if (table == null) return false;
        String key = group == null ? resolvedGroup(table) : group;
        List<ScheduleExtractor.Lesson> rows = key == null ? null : table.groups.get(key);
        return rows != null && rows.stream().anyMatch(lesson -> !lesson.merged);
    }

    private void attachCollapsingHeader(FrameLayout mount, LinearLayout page, View anchor,
                                        LocalDate date, String group) {
        LinearLayout compact = Bento.card(ui, false);
        compact.setPadding(ui.dp(Bento.L), ui.dp(Bento.S), ui.dp(Bento.L), ui.dp(Bento.S));
        compact.addView(iconLabel(Icon.CALENDAR, FULL_DATE.format(date) + (group == null ? "" : " · " + group), ui.ink));
        Bento.action(ui, compact, ui.surface, this::chooseDate);
        FrameLayout holder = new FrameLayout(this);
        holder.setBackgroundColor(ui.background);
        holder.setVisibility(View.INVISIBLE);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        params.setMargins(ui.dp(Bento.L), 0, ui.dp(Bento.L), ui.dp(Bento.XS));
        holder.addView(compact, params);
        mount.addView(holder, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        ScrollView viewport = scroll;
        scheduleCollapseOffset = 0;
        page.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            scheduleCollapseOffset = anchor.getTop();
            updateCompactHeader(holder, viewport.getScrollY());
        });
        viewport.setOnScrollChangeListener((v, x, y, oldX, oldY) -> {
            updateCompactHeader(holder, y);
            onTabScroll(SCHEDULE, y - oldY, y == 0);
        });
    }

    private void updateCompactHeader(View compact, int scrollY) {
        float range = ui.dp(48);
        float fraction = scheduleCollapseOffset == 0 ? 0f
                : Math.max(0f, Math.min(1f, 1f + (scrollY - scheduleCollapseOffset) / range));
        compact.setVisibility(fraction > 0f ? View.VISIBLE : View.INVISIBLE);
        compact.setAlpha(fraction);
        compact.setTranslationY(-(1f - fraction) * range);
    }

    private View timerCard() {
        LinearLayout card = Bento.card(ui, false);
        LinearLayout top = iconLabel(Icon.CLOCK, "", ui.muted);
        timerCaption = (TextView) top.getChildAt(1);
        card.addView(top);
        dayStatus = ui.text("", 16, ui.ink, true);
        countdown = Bento.digits(ui, "", 32, ui.accent);
        timerDetail = ui.text("", 14, ui.muted, false);
        addWithTop(card, countdown, Bento.XS);
        card.addView(timerDetail);
        card.addView(dayStatus);
        timer = card;
        return card;
    }

    private View skeleton() {
        LinearLayout card = Bento.card(ui, false);
        card.setContentDescription("Загрузка расписания");
        card.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        for (int i = 0; i < 3; i++) {
            View placeholder = new View(this);
            placeholder.setBackground(ui.rounded(ui.soft, Bento.RADIUS, 0));
            addWithTopFixed(card, placeholder, i == 0 ? 0 : Bento.M, i == 0 ? 180 : -1, i == 0 ? 20 : 48);
        }
        if (ui.duration(1500) > 0) {
            ValueAnimator pulse = ValueAnimator.ofFloat(1f, .55f, 1f);
            pulse.setDuration(ui.duration(1500));
            pulse.setRepeatCount(ValueAnimator.INFINITE);
            pulse.addUpdateListener(value -> card.setAlpha((float) value.getAnimatedValue()));
            card.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View view) {
                    if (visible && tab == SCHEDULE) pulse.start();
                }
                @Override public void onViewDetachedFromWindow(View view) { pulse.cancel(); }
            });
            skeletonPulse = pulse;
        }
        return card;
    }

    private ValueAnimator skeletonPulse;

    private void updateStatus() {
        LinearLayout block = scheduleUpdateStatus;
        if (block == null) return;
        block.removeAllViews();
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        String label = refreshing ? "Проверяем расписание…"
                : lastChecked > 0 ? "Последняя проверка · " + CHECKED.format(Instant.ofEpochMilli(lastChecked))
                : "Расписание ещё не проверялось";
        TextView timestamp = ui.text(label, 12, ui.muted, false);
        timestamp.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        row.addView(timestamp, new LinearLayout.LayoutParams(0, -2, 1));
        if (!loadingCache && !refreshing && settings.get(Toggle.REFRESH_BUTTON)) {
            row.addView(iconButton(Icon.REFRESH, "Проверить расписание", () -> startRefresh(true)));
        }
        block.addView(row);
        if (networkProblem != null) {
            addWithTop(block, ui.text(networkProblem + (currentDay() != null ? " · Сохранённые данные" : ""),
                    14, ui.warning, false), Bento.XS);
        }
        if (refreshSummary != null && !refreshing) {
            TextView success = ui.text(refreshSummary, 14,
                    "Проверка отменена".equals(refreshSummary) ? ui.muted : ui.breakInk, false);
            success.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            addWithTop(block, success, Bento.XS);
        }
        if (updateProblem != null && !refreshing) {
            if (!updateProblem.equals(networkProblem)) {
                TextView detail = ui.text(updateProblem, 14, ui.error, false);
                detail.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
                addWithTop(block, detail, Bento.XS);
            }
            if (currentDay() != null) addWithTop(block, ui.button("Повторить", false, () -> startRefresh(true)), Bento.XS);
        }
    }

    private boolean isShowingOriginal() {
        return originalFormat != null && (archiveOriginalDate == null ? tab == SCHEDULE : tab == ARCHIVE);
    }

    private void openOriginal(ScheduleRepository.Day day, String format, boolean fromArchive) {
        rememberScroll();
        if (original != null) {
            int source = archiveOriginalDate == null ? SCHEDULE : ARCHIVE;
            original.close();
            original = null;
            dirtyTabs[source] = true;
        }
        archiveOriginalDate = fromArchive ? day.date : null;
        originalFormat = format;
        originalPage = 0;
        originalViewport = null;
        render(Motion.ORIGINAL);
    }

    private void addOriginal(LinearLayout screen, ScheduleRepository.Day day, File file) {
        addHeader(screen, "Оригинал", FULL_DATE.format(day.date) + " · " + originalFormat,
                Icon.LEFT, tab == ARCHIVE ? "Вернуться в архив" : "Вернуться к расписанию", this::leaveOriginal);
        original = new ScheduleOriginalView(ui, file, "PDF".equals(originalFormat), viewer,
                originalPage, originalViewport);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, 0, 1);
        params.setMargins(ui.dp(Bento.L), 0, ui.dp(Bento.L), dockHidden[tab] ? ui.dp(Bento.S) : navClearance());
        screen.addView(original, params);
    }

    private void leaveOriginal() {
        archiveOriginalDate = null;
        originalFormat = null;
        originalPage = 0;
        originalViewport = null;
        render(Motion.ORIGINAL);
    }

    private final Map<LessonTimeline.Entry, View> breakRows = new LinkedHashMap<>();
    private int placedFinishedBreaks;
    private LinearLayout upcomingCards;

    private void showCards(LinearLayout page, LocalDate date, String group, List<ScheduleExtractor.Lesson> lessons) {
        cardDate = date;
        cardZone = ZoneId.systemDefault();
        timeline = LessonTimeline.sorted(date, cardZone, lessons);
        LinearLayout completed = Bento.card(ui, false);
        completedSummary = ui.text("", 16, ui.ink, true);
        LinearLayout summary = iconLabel(Icon.CHECK, completedSummary, ui.completed);
        summary.addView(new Icon(ui, Icon.DOWN, ui.accent), new LinearLayout.LayoutParams(ui.dp(24), ui.dp(24)));
        Bento.action(ui, summary, ui.surface, () -> {
            showCompleted = !showCompleted;
            updateCompletedDisclosure();
        });
        completed.addView(summary);
        completedCards = new LinearLayout(this) {
            private final android.graphics.Paint divider = new android.graphics.Paint();

            @Override protected void dispatchDraw(android.graphics.Canvas canvas) {
                super.dispatchDraw(canvas);
                divider.setColor(ui.stroke);
                int thickness = Math.max(1, ui.dp(1));
                for (int i = 0; i < getChildCount(); i++) {
                    View child = getChildAt(i);
                    if (!child.isClickable() || (i > 0 && !getChildAt(i - 1).isClickable())) continue;
                    int y = child.getTop() - ui.dp(Bento.M) / 2;
                    canvas.drawRect(0, y, getWidth(), y + thickness, divider);
                }
            }
        };
        completedCards.setOrientation(LinearLayout.VERTICAL);
        completed.addView(completedCards);
        addWithTop(page, completed, Bento.M);

        upcomingCards = column();
        page.addView(upcomingCards);
        Map<String, Integer> slotOccurrences = new LinkedHashMap<>();
        for (LessonTimeline.Entry entry : timeline) {
            if (entry.lesson.merged) {
                breakRows.put(entry, breakDivider(entry));
                continue;
            }
            String slot = Uri.encode(entry.lesson.number) + "/" + (entry.start == null
                    ? Uri.encode(entry.lesson.subject) : entry.start.toLocalTime().toString());
            int occurrence = slotOccurrences.merge(slot, 1, Integer::sum);
            String key = date + "/" + Uri.encode(group) + "/" + slot + "/" + occurrence;
            lessonCards.add(new LessonCard(entry, key));
        }
        updateTimeline(ZonedDateTime.now(cardZone));
        if (animateNextCards) {
            animateNextCards = false;
            animateVisibleCards(page, new ArrayList<>(lessonCards), scroll);
        }
    }

    private View breakDivider(LessonTimeline.Entry entry) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        boolean lunch = entry.lesson.kind == ScheduleExtractor.Lesson.Kind.LUNCH;
        String subject = lessonTitle(entry.lesson);
        if (!timeRange(entry).isEmpty()) subject += " · " + timeRange(entry);
        if (!lessonDuration(entry).isEmpty()) subject += " · " + lessonDuration(entry);
        LinearLayout label = iconLabel(lunch ? Icon.BREAK : Icon.INFO, subject, lunch ? ui.breakInk : ui.muted);
        ((TextView) label.getChildAt(1)).setMaxWidth(ui.dp(Math.max(100,
                getResources().getConfiguration().screenWidthDp - 130)));
        label.getChildAt(1).setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams middle = new LinearLayout.LayoutParams(-2, -2);
        middle.setMargins(ui.dp(Bento.S), 0, ui.dp(Bento.S), 0);
        for (int i = 0; i < 2; i++) {
            View line = new View(this);
            line.setBackgroundColor(ui.stroke);
            row.addView(line, new LinearLayout.LayoutParams(0, ui.dp(1), 1));
            if (i == 0) row.addView(label, middle);
        }
        return row;
    }

    private void positionLessonCards(ZonedDateTime now, int finishedBreaks) {
        int completedCount = 0;
        for (LessonCard card : lessonCards) {
            if (card.previous == LessonTimeline.State.PAST) completedCount++;
        }
        int lessons = 0, completed = 0, remaining = 0;
        for (LessonTimeline.Entry entry : timeline) {
            LessonCard card = entry.lesson.merged ? null : lessonCards.get(lessons++);
            View view = card == null ? breakRows.get(entry) : card.layout;
            boolean past = card != null ? card.previous == LessonTimeline.State.PAST
                    : completedCount > 0 && entry.finishedBreak(now);
            LinearLayout parent = past ? completedCards : upcomingCards;
            int index = past ? completed++ : remaining++;
            if (view.getParent() == parent && parent.indexOfChild(view) == index) continue;
            if (view.getParent() instanceof ViewGroup old) old.removeView(view);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.topMargin = ui.dp(Bento.M);
            parent.addView(view, index, params);
        }
        placedFinishedBreaks = finishedBreaks;
        ((View) completedCards.getParent()).setVisibility(completedCount == 0 ? View.GONE : View.VISIBLE);
        setText(completedSummary, "Завершённые занятия · " + completedCount);
        updateCompletedDisclosure();
    }

    private void updateCompletedDisclosure() {
        completedCards.setVisibility(showCompleted ? View.VISIBLE : View.GONE);
        ViewGroup summary = (ViewGroup) ((ViewGroup) completedCards.getParent()).getChildAt(0);
        summary.getChildAt(2).setRotation(showCompleted ? 180f : 0f);
        if (Build.VERSION.SDK_INT >= 30) summary.setStateDescription(showCompleted ? "Раскрыто" : "Свёрнуто");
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
                    if (!card.layout.isShown() || location[1] >= bottom) continue;
                    if (location[1] + card.layout.getHeight() <= top) continue;
                    ui.animate(card.layout, Motion.CARD, (long) Bento.STAGGER * index++);
                    if (index == 4) break;
                }
                return true;
            }
        });
    }

    private final class LessonCard {
        final LessonTimeline.Entry entry;
        final LinearLayout layout = Bento.card(ui, false);
        final LinearLayout status;
        final TextView label;
        final View dot;
        final TextView subject;
        final Icon disclosure;
        final TextView time;
        final Bento.Progress progress = new Bento.Progress(ui);
        final TextView progressLabel;
        LessonTimeline.State previous;
        final InlineExpansion details;
        final String key;

        LessonCard(LessonTimeline.Entry entry, String homeworkKey) {
            this.entry = entry;
            key = homeworkKey;
            ScheduleExtractor.Lesson lesson = entry.lesson;
            status = new LinearLayout(MainActivity.this);
            status.setGravity(Gravity.CENTER_VERTICAL);
            dot = Bento.dot(ui, ui.accent, 6);
            status.addView(dot);
            label = ui.text("", 12, ui.accent, true);
            LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(-2, -2);
            labelParams.setMarginStart(ui.dp(Bento.S));
            status.addView(label, labelParams);
            layout.addView(status);
            subject = ui.text(lessonTitle(lesson), 20, ui.ink, true);
            LinearLayout title = new LinearLayout(MainActivity.this);
            title.setGravity(Gravity.CENTER_VERTICAL);
            title.addView(subject, new LinearLayout.LayoutParams(0, -2, 1));
            disclosure = new Icon(ui, Icon.DOWN, ui.muted);
            title.addView(disclosure, squareParams(ui.dp(20), Bento.S, 0));
            layout.addView(title);
            if (!lesson.time.isEmpty()) {
                LinearLayout timeBox = Bento.card(ui, true);
                String duration = lessonDuration(entry);
                timeBox.addView(iconLabel(Icon.CLOCK, duration.isEmpty() ? "Время занятия" : "Время занятия · " + duration, ui.muted));
                time = Bento.digits(ui, timeRange(entry), 24, ui.ink);
                addWithTop(timeBox, time, Bento.XS);
                addWithTop(layout, timeBox, Bento.M);
            } else {
                time = null;
            }
            String type = lessonType(lesson);
            int kindColor = "Экзамен".equals(type) ? ui.exam : type.startsWith("Зачёт") ? ui.credit : ui.ink;
            boolean online = lesson.kind == ScheduleExtractor.Lesson.Kind.ONLINE;
            LinearLayout venue = metadata(Icon.ROOM, online ? "Формат" : "Аудитория",
                    online ? "Дистанционно" : lesson.hasRoomDetails() ? lesson.room : "Не указана",
                    online ? ui.onlineLesson.accent : ui.ink);
            addWithTop(layout, Bento.pair(ui, metadata(Icon.DOCUMENT, "Тип занятия",
                    type.isEmpty() ? "Не указан" : type, kindColor), venue, Bento.stack(ui, 325)), Bento.M);
            addWithTopFixed(layout, progress, Bento.M, -1, 4);
            progressLabel = ui.text("", 12, ui.muted, false);
            addWithTop(layout, progressLabel, Bento.XS);
            details = new InlineExpansion(ui, () -> lessonDetails(entry, homeworkKey));
            layout.addView(details, new LinearLayout.LayoutParams(-1, -2));
            Bento.action(ui, layout, ui.surface, () -> {
                haptic(layout, 0);
                boolean open = !details.isExpanded();
                expandedLessonKey = open ? key : null;
                for (LessonCard card : lessonCards) card.setExpanded(open && card == this, true);
            });
            layout.setStateListAnimator(null);
            if (Build.VERSION.SDK_INT >= 28) layout.setScreenReaderFocusable(true);
            setExpanded(key.equals(expandedLessonKey), false);
        }

        void setExpanded(boolean open, boolean animate) {
            if (!open && details.hasFocus()) hideInlineKeyboard(details, layout);
            details.setExpanded(open, animate);
            disclosure.setRotation(open ? 180f : 0f);
            expansionState(layout, open);
        }

        boolean show(LessonTimeline.State state, ZonedDateTime now) {
            boolean changed = state != previous;
            if (changed) {
                previous = state;
                boolean current = state == LessonTimeline.State.CURRENT;
                boolean next = state == LessonTimeline.State.NEXT && settings.highlightNext();
                boolean past = state == LessonTimeline.State.PAST;
                int color = past ? ui.completed : ui.accent;
                String description = current ? "Сейчас" : next ? "Следующая" : past ? "Завершено" : "";
                setText(label, description);
                status.setVisibility(description.isEmpty() ? View.GONE : View.VISIBLE);
                label.setTextColor(color);
                dot.setBackground(ui.rounded(color, 3, 0));
                if (time != null) time.setTextColor(current || next ? ui.accent : ui.ink);
                subject.setTextColor(past && settings.dimPast() ? ui.completed : ui.ink);
                boolean measure = current && entry.start != null && entry.end != null && entry.end.isAfter(entry.start);
                progress.setVisibility(measure ? View.VISIBLE : View.GONE);
                progressLabel.setVisibility(measure ? View.VISIBLE : View.GONE);
            }
            if (progress.getVisibility() == View.VISIBLE) {
                long elapsed = java.time.Duration.between(entry.start, now).getSeconds();
                long total = java.time.Duration.between(entry.start, entry.end).getSeconds();
                progress.update(Math.max(0f, Math.min(1f, (float) elapsed / total)));
                setText(progressLabel, "Прошло " + elapsed / 60 + " мин · Осталось "
                        + LessonTimeline.minutesUntil(now, entry.end) + " мин");
            }
            return changed;
        }
    }

    private static String lessonTitle(ScheduleExtractor.Lesson lesson) {
        return lesson.subject.isEmpty() ? "Занятие" : lesson.subject;
    }

    private static String lessonType(ScheduleExtractor.Lesson lesson) {
        String subject = lesson.subject.toLowerCase(RUSSIAN).trim();
        if (subject.matches("^дифференцированный зач[её]т([\\s:—–-].*)?$")) return "Зачёт с оценкой";
        if (subject.matches("^зач[её]т([\\s:—–-].*)?$")) return "Зачёт";
        if (subject.matches("^экзамен([\\s:—–-].*)?$")) return "Экзамен";
        if (subject.matches("^лекция([\\s:—–-].*)?$")) return "Лекция";
        if (subject.equals("практика") || subject.matches("^практическое занятие([\\s:—–-].*)?$")) return "Практика";
        return "";
    }

    private static String timeRange(LessonTimeline.Entry entry) {
        return entry.lesson.time.replaceAll(" *[–—-] *", " — ");
    }

    private static String lessonDuration(LessonTimeline.Entry entry) {
        if (entry.start == null || entry.end == null || !entry.end.isAfter(entry.start)) return "";
        return java.time.Duration.between(entry.start, entry.end).toMinutes() + " мин";
    }

    private View lessonDetails(LessonTimeline.Entry entry, String key) {
        ScheduleExtractor.Lesson lesson = entry.lesson;
        LinearLayout body = column();
        if (lesson.kind == ScheduleExtractor.Lesson.Kind.ONLINE && lesson.hasRoomDetails()) addWithTop(body,
                metadata(Icon.ROOM, "Аудитория", lesson.room, ui.ink), Bento.S);
        if (!lesson.number.isEmpty()) addWithTop(body, metadata(Icon.CALENDAR, "Номер пары", lesson.number, ui.ink), Bento.M);
        TextView title = ui.text("Домашнее задание", 16, ui.ink, true);
        EditText input = editText("Запись сохраняется на устройстве");
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setMinHeight(ui.dp(72));
        input.setText(homework.getString(key, ""));
        title.setLabelFor(input.getId());
        addWithTop(body, title, Bento.L);
        addWithTop(body, input, Bento.S);
        watchText(input, value -> {
            SharedPreferences.Editor change = homework.edit();
            if (value.isEmpty()) change.remove(key);
            else change.putString(key, value);
            change.apply();
        });
        return body;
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
        ZonedDateTime now = ZonedDateTime.now();
        if (tab != SCHEDULE || isShowingOriginal() || cardDate == null) return;
        if (!now.getZone().equals(cardZone)) {
            // A time-zone change invalidates the resolved offsets, including overnight lessons.
            rerenderData();
        } else {
            updateTimeline(now);
        }
    }

    private void updateTimeline(ZonedDateTime now) {
        LessonTimeline status = new LessonTimeline(timeline, now);
        boolean changed = false;
        for (LessonCard card : lessonCards) changed |= card.show(status.state(card.entry, now), now);
        int finishedBreaks = 0;
        for (LessonTimeline.Entry entry : breakRows.keySet()) {
            if (entry.finishedBreak(now)) finishedBreaks++;
        }
        if (completedCards != null && (changed || finishedBreaks != placedFinishedBreaks
                || !((View) completedCards.getParent()).isLaidOut())) {
            positionLessonCards(now, finishedBreaks);
        }
        if (timer == null) return;
        boolean today = cardDate.equals(now.toLocalDate());
        timer.setVisibility(today ? View.VISIBLE : View.GONE);
        if (!today) return;
        LessonTimeline.Entry lunch = timeline.stream()
                .filter(entry -> entry.lesson.kind == ScheduleExtractor.Lesson.Kind.LUNCH && entry.current(now))
                .findFirst().orElse(null);
        String state = lunch == null ? dayLabel(cardDate, status, now) : "Обед";
        setText(dayStatus, state);
        ZonedDateTime target = lunch != null ? lunch.end : status.current != null ? status.current.end
                : status.next == null ? null : status.next.start;
        boolean showTimer = target != null && settings.countdown();
        timerCaption.setVisibility(showTimer ? View.VISIBLE : View.GONE);
        countdown.setVisibility(showTimer ? View.VISIBLE : View.GONE);
        timerDetail.setVisibility(showTimer ? View.VISIBLE : View.GONE);
        dayStatus.setVisibility(showTimer ? View.GONE : View.VISIBLE);
        if (!showTimer) return;
        String caption = lunch != null ? "До конца обеда" : status.current != null ? "До конца занятия"
                : "Занятия ещё не начались".equals(state) ? "До начала занятий" : "До следующего занятия";
        setText(timerCaption, caption);
        setText(countdown, duration(now, target));
        setText(timerDetail, (lunch != null || status.current != null ? "Окончание в " : "Начало в ")
                + CLOCK_TIME.format(target));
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
        BentoBottomSheet sheet = createSheet("Выбор даты");
        LocalDate date = selectedDay == null ? LocalDate.now(COLLEGE_ZONE) : selectedDay;
        java.time.YearMonth[] month = {java.time.YearMonth.from(date)};
        EditText search = editText("Число, месяц или ДД.ММ.ГГГГ");
        search.setSingleLine(true);
        search.setContentDescription("Поиск по дате");
        sheet.body.addView(search);
        LinearLayout calendar = column();
        LinearLayout results = column();
        addWithTop(sheet.body, calendar, Bento.M);
        addWithTop(sheet.body, results, Bento.M);
        Runnable draw = () -> {
            calendar.removeAllViews();
            results.removeAllViews();
            String query = search.getText().toString().trim().toLowerCase(RUSSIAN).replace('/', '.');
            if (!query.isEmpty()) {
                for (ScheduleRepository.Day offered : days) {
                    String full = FULL_DATE.format(offered.date) + " · " + WEEKDAY.format(offered.date);
                    if (!full.toLowerCase(RUSSIAN).contains(query) && !NUMERIC_DATE.format(offered.date).contains(query)
                            && !offered.date.toString().contains(query)) continue;
                    addWithTop(results, settingRow(full, offered.date.equals(date), 0,
                            () -> selectDate(sheet, offered.date)), Bento.XS);
                }
                if (results.getChildCount() == 0) results.addView(ui.text("Даты не найдены", 16, ui.muted, false));
                return;
            }
            LinearLayout monthBar = new LinearLayout(this);
            monthBar.setGravity(Gravity.CENTER_VERTICAL);
            monthBar.addView(iconButton(Icon.LEFT, "Предыдущий месяц", () -> {
                month[0] = month[0].minusMonths(1);
                redrawCalendar(calendar, date, month, sheet);
            }));
            TextView label = ui.text(monthTitle(month[0]), 18, ui.ink, true);
            label.setGravity(Gravity.CENTER);
            monthBar.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
            monthBar.addView(iconButton(Icon.RIGHT, "Следующий месяц", () -> {
                month[0] = month[0].plusMonths(1);
                redrawCalendar(calendar, date, month, sheet);
            }));
            calendar.addView(monthBar);
            addMonthCells(calendar, date, month[0], sheet);
        };
        watchText(search, ignored -> draw.run());
        draw.run();
        addWithTop(sheet.body, ui.button("Сегодня", false, () -> selectDate(sheet, LocalDate.now(COLLEGE_ZONE))), Bento.S);
        sheet.show();
    }

    private void redrawCalendar(LinearLayout calendar, LocalDate date, java.time.YearMonth[] month, BentoBottomSheet sheet) {
        LinearLayout bar = (LinearLayout) calendar.getChildAt(0);
        ((TextView) bar.getChildAt(1)).setText(monthTitle(month[0]));
        calendar.removeViews(1, calendar.getChildCount() - 1);
        addMonthCells(calendar, date, month[0], sheet);
    }

    private void addMonthCells(LinearLayout calendar, LocalDate selected, java.time.YearMonth month, BentoBottomSheet sheet) {
        LocalDate first = month.atDay(1);
        LocalDate monday = first.minusDays(first.getDayOfWeek().getValue() - 1L);
        ScheduleRepository.Day selectedDocument = currentDay();
        ScheduleExtractor.Result result = selectedDocument == null ? null : parsed.get(revision(selectedDocument));
        String group = result == null ? selectedGroup : resolvedGroup(result);
        android.widget.HorizontalScrollView viewport = new android.widget.HorizontalScrollView(this);
        viewport.setFillViewport(true);
        viewport.setHorizontalScrollBarEnabled(false);
        LinearLayout weeks = column();
        LinearLayout names = new LinearLayout(this);
        for (String name : new String[]{"Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс"}) {
            TextView text = ui.text(name, 12, ui.muted, true);
            text.setGravity(Gravity.CENTER);
            names.addView(text, new LinearLayout.LayoutParams(ui.dp(Bento.TARGET), -2, 1));
        }
        weeks.addView(names);
        LocalDate end = month.atEndOfMonth();
        for (LocalDate day = monday; !day.isAfter(end); day = day.plusWeeks(1)) {
            weeks.addView(calendarRow(day, selected, group, month, value -> selectDate(sheet, value)),
                    new LinearLayout.LayoutParams(-1, -2));
        }
        viewport.addView(weeks, new android.widget.HorizontalScrollView.LayoutParams(-1, -2));
        calendar.addView(viewport, new LinearLayout.LayoutParams(-1, -2));
    }

    private void selectDate(BentoBottomSheet sheet, LocalDate date) {
        sheet.dismiss();
        openDay(date);
    }

    private LinearLayout groupCard(String label, String selected, List<String> options, boolean inSettings) {
        LinearLayout card = column();
        card.setBackground(ui.rounded(ui.surface, Bento.RADIUS, 0));
        card.setClipToOutline(true);
        LinearLayout heading = Bento.card(ui, false);
        Icon arrow = new Icon(ui, Icon.DOWN, ui.accent);
        LinearLayout title = new LinearLayout(this);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.addView(ui.text(label, 14, ui.muted, false), new LinearLayout.LayoutParams(0, -2, 1));
        title.addView(arrow, squareParams(ui.dp(16), Bento.XS, 0));
        heading.addView(title);
        TextView value = ui.text(groupValue(selected, inSettings), 20, ui.ink, true);
        addWithTop(heading, value, Bento.XS);
        card.addView(heading, new LinearLayout.LayoutParams(-1, -2));
        if (options.isEmpty() && !inSettings) return card;
        Runnable[] refreshOptions = {null};
        InlineExpansion expansion = new InlineExpansion(ui, () -> groupOptions(options, selected, inSettings,
                choice -> {
                    haptic(heading, 1);
                    heading.performClick();
                    setGroup(choice);
                    if (inSettings) {
                        setText(value, groupValue(selectedGroup, true));
                        if (refreshOptions[0] != null) refreshOptions[0].run();
                    }
                }, refreshOptions));
        card.addView(expansion, new LinearLayout.LayoutParams(-1, -2));
        Bento.action(ui, heading, Color.TRANSPARENT, () -> {
            boolean open = !expansion.isExpanded();
            if (!inSettings) scheduleGroupExpanded = open;
            if (!open && expansion.hasFocus()) hideInlineKeyboard(expansion, heading);
            arrow.setRotation(open ? 180f : 0f);
            expansionState(heading, open);
            expansion.setExpanded(open, true);
        });
        heading.setStateListAnimator(null);
        if (Build.VERSION.SDK_INT >= 28) heading.setScreenReaderFocusable(true);
        boolean open = !inSettings && scheduleGroupExpanded;
        expansion.setExpanded(open, false);
        expansionState(heading, open);
        arrow.setRotation(open ? 180f : 0f);
        return card;
    }

    private View groupOptions(List<String> groups, String initial, boolean inSettings,
                              java.util.function.Consumer<String> select, Runnable[] refreshOptions) {
        ScrollView options = new ScrollView(this) {
            @Override protected void onMeasure(int width, int height) {
                int limit = !inSettings && MeasureSpec.getMode(height) != MeasureSpec.UNSPECIFIED
                        ? MeasureSpec.getSize(height)
                        : ui.dp(Math.min(240, Math.max(100, getResources().getConfiguration().screenHeightDp / 3)));
                super.onMeasure(width, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST));
            }

            @Override public boolean dispatchTouchEvent(MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN && getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                return super.dispatchTouchEvent(event);
            }
        };
        options.setVerticalScrollBarEnabled(true);
        options.setScrollbarFadingEnabled(true);
        options.setScrollBarStyle(View.SCROLLBARS_INSIDE_INSET);
        options.setPadding(0, 0, 0, ui.dp(Bento.M));
        options.setVerticalFadingEdgeEnabled(true);
        options.setFadingEdgeLength(ui.dp(Bento.S));
        if (Build.VERSION.SDK_INT >= 29) {
            android.graphics.drawable.GradientDrawable thumb = ui.rounded(ui.muted, 2, 0);
            thumb.setSize(ui.dp(3), ui.dp(16));
            options.setVerticalScrollbarThumbDrawable(thumb);
            options.setVerticalScrollbarTrackDrawable(null);
        }
        options.setContentDescription("Список учебных групп");
        LinearLayout list = column();
        list.setPadding(ui.dp(Bento.S), 0, ui.dp(Bento.S), ui.dp(Bento.S));
        options.addView(list, new ScrollView.LayoutParams(-1, -2));
        if (!inSettings) {
            int restoredScroll = scheduleGroupScroll;
            options.setOnScrollChangeListener((view, x, y, oldX, oldY) -> scheduleGroupScroll = y);
            if (restoredScroll != 0) options.post(() -> options.scrollTo(0, restoredScroll));
        }
        Map<String, View> rows = new LinkedHashMap<>();
        for (String group : groups) {
            View row = settingRow(group, group.equals(initial), 0, () -> select.accept(group));
            rows.put(group, row);
            addWithTop(list, row, Bento.XS);
        }
        View auto = settingRow("Автовыбор", selectedGroup == null, 0, () -> select.accept(null));
        rows.put(null, auto);
        addWithTop(list, auto, Bento.XS);
        refreshOptions[0] = () -> rows.forEach((group, row) -> {
            boolean selected = java.util.Objects.equals(group, selectedGroup);
            row.setSelected(selected);
            if (row instanceof LinearLayout line && line.getChildAt(0) instanceof TextView text) {
                text.setTextColor(selected ? ui.accent : ui.ink);
                if (line.getChildCount() > 1) line.removeViewAt(1);
                if (selected) line.addView(new Icon(ui, Icon.CHECK, ui.accent), squareParams(ui.dp(16), 0, 0));
            }
        });
        if (groups.isEmpty() && inSettings) addManualGroup(list, select);
        return options;
    }

    private String groupValue(String group, boolean inSettings) {
        return group == null ? inSettings ? "Автовыбор" : "—" : group;
    }

    private void expansionState(View control, boolean open) {
        if (Build.VERSION.SDK_INT >= 30) control.setStateDescription(open ? "Раскрыто" : "Свёрнуто");
    }

    private void hideInlineKeyboard(View content, View heading) {
        android.view.inputmethod.InputMethodManager keyboard =
                getSystemService(android.view.inputmethod.InputMethodManager.class);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(content.getWindowToken(), 0);
        heading.requestFocus();
    }

    private void setGroup(String group) {
        if (java.util.Objects.equals(group, selectedGroup)) return;
        rememberScroll();
        selectedGroup = group;
        settings.setGroup(group);
        scheduleGroupScroll = 0;
        expandedLessonKey = null;
        animateNextCards = true;
        if (original == null) dirtyTabs[SCHEDULE] = true;
        render(Motion.GROUP);
        rebuildReminders();
    }

    private void addArchive(LinearLayout screen) {
        android.widget.ListView list = new android.widget.ListView(this);
        archiveList = list;
        list.setDivider(null);
        list.setClipToPadding(false);
        list.setSelector(android.R.color.transparent);
        list.setItemsCanFocus(true);
        list.setPadding(ui.dp(Bento.L), ui.dp(Bento.S), ui.dp(Bento.L), navClearance());
        list.setVerticalScrollBarEnabled(false);
        screen.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout header = column();
        header.setPadding(0, 0, 0, ui.dp(Bento.M));
        addPageTitle(header, "Архив");
        LinearLayout count = storageTile(Icon.ARCHIVE, "Расписаний", Integer.toString(days.size()));
        LinearLayout size = storageTile(Icon.ROOM, "Размер архива", sizeLabel());
        addWithTop(header, Bento.pair(ui, count, size, Bento.stack(ui, 295)), Bento.XL);
        addStorageMessage(header);
        if (days.isEmpty()) {
            addWithTop(header, loadingCache ? notice("Читаем архив…", "Загружаем сохранённые документы.")
                    : notice("Архив пока пуст", "Сохранённые расписания появятся здесь"), Bento.XXL);
        }
        list.addHeaderView(header, null, false);
        boolean single = Bento.stack(ui, 315);
        List<ArchiveRow> rows = new ArrayList<>();
        List<ScheduleRepository.Day> sorted = new ArrayList<>(days);
        sorted.sort((a, b) -> b.date.compareTo(a.date));
        java.time.YearMonth last = null;
        for (int i = 0; i < sorted.size(); i++) {
            ScheduleRepository.Day day = sorted.get(i);
            java.time.YearMonth month = java.time.YearMonth.from(day.date);
            if (!month.equals(last)) rows.add(new ArchiveRow(month, null, null));
            ScheduleRepository.Day next = i + 1 < sorted.size() ? sorted.get(i + 1) : null;
            boolean combine = !single && next != null && java.time.YearMonth.from(next.date).equals(month);
            rows.add(new ArchiveRow(null, day, combine ? next : null));
            if (combine) i++;
            last = month;
        }
        list.setAdapter(new android.widget.BaseAdapter() {
            @Override public int getCount() { return rows.size(); }
            @Override public Object getItem(int position) { return rows.get(position); }
            @Override public long getItemId(int position) { return position; }
            @Override public boolean isEnabled(int position) { return false; }
            @Override public View getView(int position, View recycled, ViewGroup parent) {
                ArchiveRow row = rows.get(position);
                LinearLayout wrapper = recycled instanceof LinearLayout ? (LinearLayout) recycled : column();
                wrapper.removeAllViews();
                if (row.month != null) {
                    TextView heading = ui.text(monthTitle(row.month), 18, ui.ink, true);
                    markHeading(heading);
                    addWithTop(wrapper, heading, Bento.M);
                } else {
                    View first = archiveTile(row.first);
                    View tiles = single ? first : Bento.pair(ui, first,
                            row.second == null ? new View(MainActivity.this) : archiveTile(row.second), false);
                    addWithTop(wrapper, tiles, Bento.M);
                }
                return wrapper;
            }
        });
        list.setSelectionFromTop(Math.min(archivePosition[0], rows.size()), archivePosition[1]);
        list.setOnScrollListener(new android.widget.AbsListView.OnScrollListener() {
            private int first = archivePosition[0], top = archivePosition[1];
            @Override public void onScrollStateChanged(android.widget.AbsListView view, int state) {}
            @Override public void onScroll(android.widget.AbsListView view, int position, int count, int total) {
                View item = view.getChildAt(0);
                if (item == null) return;
                int nextTop = item.getTop() - view.getPaddingTop();
                int delta = position == first ? top - nextTop : Integer.signum(position - first) * ui.dp(32);
                onTabScroll(ARCHIVE, delta, position == 0 && nextTop >= 0);
                first = position;
                top = nextTop;
            }
        });
    }

    private record ArchiveRow(java.time.YearMonth month, ScheduleRepository.Day first, ScheduleRepository.Day second) {}

    private LinearLayout storageTile(int icon, String label, String value) {
        LinearLayout tile = Bento.card(ui, false);
        tile.addView(iconLabel(icon, label, ui.muted));
        addWithTop(tile, Bento.digits(ui, value, 24, ui.ink), Bento.S);
        return tile;
    }

    private View archiveTile(ScheduleRepository.Day day) {
        LinearLayout card = Bento.card(ui, false);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(new Icon(ui, Icon.CALENDAR, ui.accent), new LinearLayout.LayoutParams(ui.dp(24), ui.dp(24)));
        row.addView(new View(this), new LinearLayout.LayoutParams(0, 0, 1));
        row.addView(iconButton(Icon.MORE, "Действия за " + FULL_DATE.format(day.date),
                () -> archiveActions(day, true)));
        card.addView(row);
        card.addView(Bento.digits(ui, String.format(RUSSIAN, "%02d", day.date.getDayOfMonth()), 32, ui.ink));
        card.addView(ui.text(capitalize(day.date.format(DateTimeFormatter.ofPattern("MMMM", RUSSIAN))), 16, ui.ink, true));
        addWithTop(card, ui.text(capitalize(WEEKDAY.format(day.date)), 14, ui.muted, false), Bento.XS);
        LinearLayout formats = Bento.card(ui, true);
        formats.setPadding(ui.dp(Bento.S), ui.dp(Bento.S), ui.dp(Bento.S), ui.dp(Bento.S));
        formats.addView(ui.text(day.pdf != null && day.png != null ? "PDF · PNG" : day.pdf != null ? "PDF" : "PNG",
                14, ui.accent, true));
        addWithTop(card, formats, Bento.M);
        Bento.action(ui, card, ui.surface, () -> archiveActions(day, false));
        return card;
    }

    private void archiveActions(ScheduleRepository.Day day, boolean additional) {
        BentoBottomSheet sheet = createSheet((additional ? "Действия · " : "") + FULL_DATE.format(day.date));
        if (day.pdf != null) addSetting(sheet.body, "Открыть PDF", null, () -> {
            sheet.dismiss();
            openOriginal(day, "PDF", true);
        });
        if (day.png != null) addSetting(sheet.body, "Открыть PNG", null, () -> {
            sheet.dismiss();
            openOriginal(day, "PNG", true);
        });
        if (additional) {
            addSetting(sheet.body, "Показать расписание", null, () -> {
                sheet.dismiss();
                openDay(day.date);
            });
            if (!changingStorage) {
                if (day.pdf != null) addDestructive(sheet.body, "Удалить PDF", () -> confirmDelete(day.date, "PDF"));
                if (day.png != null) addDestructive(sheet.body, "Удалить PNG", () -> confirmDelete(day.date, "PNG"));
            }
        }
        sheet.show();
    }

    private void confirmDelete(LocalDate date, String format) {
        confirm("Удалить " + format + " за " + FULL_DATE.format(date) + "?",
                "Документ исчезнет из локального архива.", "Удалить",
                () -> changeStorage(() -> repository.deleteDocument(date, format.toLowerCase(Locale.ROOT)),
                        "Документ удалён.", true));
    }

    private void confirm(String title, String detail, String action, Runnable onConfirm) {
        BentoBottomSheet sheet = settingsPage >= 0 ? settingsChoice(title) : createSheet(title);
        sheet.body.addView(ui.text(detail, 16, ui.muted, false));
        addDestructive(sheet.body, action, () -> {
            haptic(sheet.body, 1);
            sheet.dismiss();
            onConfirm.run();
        });
        addWithTop(sheet.body, ui.button("Отмена", false, sheet::dismiss), Bento.XS);
        sheet.show();
    }

    private void addDestructive(LinearLayout parent, String label, Runnable action) {
        TextView button = ui.button(label, false, action);
        button.setTextColor(ui.error);
        addWithTop(parent, button, Bento.S);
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
        if (tab != SETTINGS) return;
        if (page < 0) {
            if (activeSheet != null) activeSheet.dismiss();
            return;
        }
        BentoBottomSheet sheet = createSheet(SETTINGS_PAGES[page]);
        settingsPanel = sheet;
        settingsPage = page;
        addSettingsOptions(sheet.body);
        sheet.setOnDismissListener(dialog -> {
            if (activeSheet == sheet) {
                activeSheet = null;
                settingsPage = -1;
                settingsPageScroll = 0;
            }
        });
        sheet.show();
        if (settingsPageScroll != 0) sheet.scroll.post(() -> sheet.scroll.scrollTo(0, settingsPageScroll));
    }

    private BentoBottomSheet settingsChoice(String title) {
        int page = settingsPage;
        rememberScroll();
        BentoBottomSheet sheet = createSheet(title);
        sheet.setOnDismissListener(dialog -> {
            if (activeSheet == sheet) {
                activeSheet = null;
                if (!destroyed && tab == SETTINGS) openSettingsPage(page);
            }
        });
        return sheet;
    }

    private void addSettings(LinearLayout screen) {
        LinearLayout box = scrolling(mount(screen));
        addPageTitle(box, "Настройки");
        scrollHasData = true;
        String[] descriptions = {"Тема, акцент и размер текста", "Движение и тактильный отклик",
                "Группа, таймер и выделение занятий", "Фоновые проверки и напоминания",
                "Архив и временные файлы", "Версия, обновление и источник расписания"};
        int[] icons = {Icon.SETTINGS, Icon.REFRESH, Icon.CALENDAR, Icon.BELL, Icon.ARCHIVE, Icon.INFO};
        View[] tiles = new View[SETTINGS_PAGES.length];
        for (int i = 0; i < tiles.length; i++) {
            int page = i;
            LinearLayout tile = Bento.card(ui, false);
            tile.addView(iconLabel(icons[i], ui.text(SETTINGS_PAGES[i], 18, ui.ink, true), ui.accent));
            addWithTop(tile, ui.text(descriptions[i], 14, ui.muted, false), Bento.S);
            if (i == 0) addWithTop(tile, appearancePreview(), Bento.M);
            Bento.action(ui, tile, ui.surface, () -> openSettingsPage(page));
            if (Build.VERSION.SDK_INT >= 28) tile.setScreenReaderFocusable(true);
            tiles[i] = tile;
        }
        boolean stack = Bento.stack(ui, 345);
        addWithTop(box, tiles[0], Bento.XL);
        addWithTop(box, Bento.pair(ui, tiles[1], tiles[2], stack), Bento.M);
        addWithTop(box, Bento.pair(ui, tiles[3], tiles[4], stack), Bento.M);
        addWithTop(box, tiles[5], Bento.M);
    }

    private View appearancePreview() {
        LinearLayout theme = metadata(Icon.SETTINGS, "Тема", themeLabel(), ui.ink);
        LinearLayout accent = Bento.card(ui, true);
        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        View swatch = new View(this);
        swatch.setBackground(ui.rounded(ui.accent, 8, 0));
        heading.addView(swatch, squareParams(ui.dp(16), 0, Bento.S));
        heading.addView(ui.text("Акцент", 14, ui.muted, false));
        accent.addView(heading);
        addWithTop(accent, ui.text(accentLabel(), 16, ui.accent, true), Bento.XS);
        return Bento.pair(ui, theme, accent, Bento.stack(ui, 300));
    }

    private String themeLabel() {
        return ui.dark && settings.palette() == SchedulePalette.AMOLED_INDEX ? "AMOLED"
                : ScheduleUi.MODES[settings.mode() - 1];
    }

    private String accentLabel() {
        return settings.palette() == SchedulePalette.AMOLED_INDEX ? "Лаванда" : ScheduleUi.PALETTES[settings.palette()];
    }

    private void addSettingsOptions(LinearLayout box) {
        checkReleaseButton = null;
        releaseStatusView = null;
        openReleaseButton = null;
        switch (settingsPage) {
            case 0:
                addWithTop(box, appearancePreview(), Bento.S);
                addSetting(box, "Тема", themeLabel(), () ->
                        chooseOption("Тема", ScheduleUi.MODES, settings.mode() - 1,
                                option -> changeNumber(NumberOption.MODE, option + 1, true)));
                addSetting(box, "Цветовая палитра", ScheduleUi.PALETTES[settings.palette()], this::choosePalette);
                addToggle(box, "Компактный режим", Toggle.COMPACT);
                addNumberPicker(box, "Размер текста", NumberOption.TEXT, "%", 85, 100, 115, 130);
                break;
            case 1:
                addNumberPicker(box, "Скорость анимаций", NumberOption.SPEED, "%", 0, 50, 75, 100, 125, 150);
                addWithTop(box, notice("Quiet Motion", "Fluid · Smooth"), Bento.S);
                addToggle(box, "Глубина нижних панелей", Toggle.GLASS);
                addToggle(box, "Тактильный отклик", Toggle.HAPTICS);
                break;
            case 2:
                addWithTop(box, groupCard("Основная группа", selectedGroup, new ArrayList<>(knownGroups), true), Bento.S);
                addToggle(box, "Действие проверки в строке обновления", Toggle.REFRESH_BUTTON);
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
                addSetting(box, "История изменений", null, () -> settingsInfo("Версия " + BuildConfig.VERSION_NAME,
                        "Bento Minimal 1.0, нижние панели и новый вид расписания, архива и настроек."));
                addSetting(box, "Источник расписания", "Сайт ЧХТК", () ->
                        settingsInfo("Источник расписания", ScheduleRepository.SCHEDULE_PAGE));
                break;
            default:
                break;
        }
    }

    private void settingsInfo(String title, String detail) {
        BentoBottomSheet sheet = settingsChoice(title);
        sheet.body.addView(ui.text(detail, 16, ui.ink, false));
        sheet.show();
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

    private void addManualGroup(LinearLayout list, java.util.function.Consumer<String> select) {
        EditText input = editText("Например, 21/2026");
        input.setSingleLine(true);
        input.setText(selectedGroup);
        addWithTop(list, input, Bento.S);
        addWithTop(list, ui.button("Сохранить", true, () -> {
            String group = input.getText().toString().replaceAll("\\s+", "")
                    .toLowerCase(Locale.ROOT).replace('a', 'а');
            if (!group.matches("[0-9]{2,3}[а-яёa-z]?/20[0-9]{2}")) {
                input.setError("Введите группу в формате 21/2026");
                return;
            }
            select.accept(group);
        }), Bento.S);
    }

    private void choosePalette() {
        BentoBottomSheet sheet = settingsChoice("Цветовая палитра");
        for (int i = 0; i < ScheduleUi.PALETTES.length; i++) {
            int option = i;
            addWithTop(sheet.body, settingRow(ScheduleUi.PALETTES[i], settings.palette() == i,
                    ScheduleUi.SWATCHES[i], () -> changeNumber(NumberOption.PALETTE, option, true)), Bento.XS);
        }
        sheet.show();
    }

    private View addSetting(LinearLayout box, String label, String value, Runnable action) {
        return addSetting(box, label, value, view -> action.run());
    }

    private View addSetting(LinearLayout box, String label, String value, java.util.function.Consumer<View> action) {
        String text = value == null ? label : label + "\n" + value;
        View row = settingRow(text, false, 0, action);
        row.setContentDescription(value == null ? label : label + ", " + value);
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
        toggle.setBackground(ui.rounded(ui.surface, Bento.RADIUS, 0));
        toggle.setThumbTintList(new android.content.res.ColorStateList(
                new int[][] {new int[] {android.R.attr.state_checked}, new int[0]},
                new int[] {ui.accent, ui.muted}));
        toggle.setTrackTintList(new android.content.res.ColorStateList(
                new int[][] {new int[] {android.R.attr.state_checked}, new int[0]},
                new int[] {ui.tint, ui.stroke}));
        toggle.setChecked(settings.get(option));
        toggle.setOnCheckedChangeListener((button, checked) -> {
            settings.set(option, checked);
            if (option == Toggle.REFRESH_BUTTON || option == Toggle.COUNTDOWN || option == Toggle.DIM_PAST
                    || option == Toggle.HIGHLIGHT_NEXT) dirtyTabs[SCHEDULE] = true;
            if (option == Toggle.COMPACT) {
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
        BentoBottomSheet sheet = settingsChoice(label);
        for (int i = 0; i < choices.length; i++) {
            int option = i;
            addWithTop(sheet.body, settingRow(choices[i], i == current, 0, () -> select.accept(option)), Bento.XS);
        }
        sheet.show();
    }

    private void changeNumber(NumberOption option, int value, boolean restyle) {
        settings.set(option, value);
        if (restyle) rebuildShell(Motion.SETTINGS);
        else if (activeSheet != null) activeSheet.dismiss();
        if (option == NumberOption.PERIOD) ScheduleBackground.configure(this);
        if (option == NumberOption.REMINDER) rebuildReminders();
    }

    private void rebuildShell(Motion motion) {
        int page = settingsPage;
        rememberScroll();
        makeShell();
        settingsPage = -1;
        render(motion);
        if (tab == SETTINGS && page >= 0) openSettingsPage(page);
    }

    private void markHeading(View heading) {
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
    }

    private View settingRow(String text, boolean selected, int swatch, Runnable action) {
        return settingRow(text, selected, swatch, view -> action.run());
    }

    private View settingRow(String text, boolean selected, int swatch, java.util.function.Consumer<View> action) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(ui.dp(Bento.TARGET));
        row.setPadding(ui.dp(13), ui.dp(5), ui.dp(12), ui.dp(5));
        Bento.action(ui, row, ui.surface, () -> action.accept(row));
        row.setSelected(selected);
        if (swatch != 0) {
            View circle = new View(this);
            circle.setBackground(ui.rounded(swatch, 20, 0));
            row.addView(circle, squareParams(ui.dp(25), 0, 11));
        }
        row.addView(ui.text(text, 15, selected ? ui.accent : ui.ink, selected),
                new LinearLayout.LayoutParams(0, -2, 1));
        if (selected) row.addView(new Icon(ui, Icon.CHECK, ui.accent), squareParams(ui.dp(23), 0, 0));
        return row;
    }

    private void updateDock(boolean immediate) {
        navigation.hide(keyboardVisible || dockHidden[tab], immediate);
        updateNavClearance();
    }

    private void onTabScroll(int source, int delta, boolean atTop) {
        if (tab != source || isShowingOriginal()) return;
        if (!dockHidden[tab]) navigation.invalidateBackdrop();
        if (atTop) {
            scrollDistance = 0;
            dockHidden[tab] = false;
            updateDock(false);
        } else if (delta != 0) {
            if (Integer.signum(scrollDistance) != Integer.signum(delta)) scrollDistance = 0;
            scrollDistance += delta;
            if (Math.abs(scrollDistance) >= ui.dp(32)) {
                boolean hide = scrollDistance > 0;
                scrollDistance = 0;
                if (hide != dockHidden[tab]) {
                    dockHidden[tab] = hide;
                    updateDock(false);
                }
            }
        }
    }

    private int navClearance() {
        return keyboardVisible ? 0 : ui.dp(Bento.dockHeight(ui) + Bento.M + Bento.S);
    }

    private void updateNavClearance() {
        int clearance = navClearance();
        for (int i = 0; i < tabScrolls.length; i++) {
            ScrollView viewport = tabScrolls[i];
            if (viewport == null) continue;
            if (viewport.getPaddingBottom() != clearance) viewport.setPadding(0, 0, 0, clearance);
        }
        if (archiveList != null && archiveList.getPaddingBottom() != clearance) {
            archiveList.setPadding(ui.dp(Bento.L), ui.dp(Bento.S), ui.dp(Bento.L), clearance);
        }
        if (original != null) {
            LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) original.getLayoutParams();
            int margin = dockHidden[tab] ? ui.dp(Bento.S) : clearance;
            if (params.bottomMargin != margin) {
                params.bottomMargin = margin;
                original.setLayoutParams(params);
            }
        }
    }

    private FrameLayout mount(LinearLayout screen) {
        FrameLayout frame = new FrameLayout(this);
        screen.addView(frame, new LinearLayout.LayoutParams(-1, 0, 1));
        return frame;
    }

    private void addPageTitle(LinearLayout page, String title) {
        TextView heading = ui.text(title, 32, ui.ink, true);
        markHeading(heading);
        addWithTop(page, heading, Bento.S);
    }

    private LinearLayout iconLabel(int icon, String label, int color) {
        return iconLabel(icon, ui.text(label, 14, color, false), color);
    }

    private LinearLayout iconLabel(int icon, TextView label, int color) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(new Icon(ui, icon, color), squareParams(ui.dp(16), 0, Bento.S));
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        return row;
    }

    private LinearLayout metadata(int icon, String label, String value, int color) {
        LinearLayout tile = Bento.card(ui, true);
        tile.addView(iconLabel(icon, label, ui.muted));
        addWithTop(tile, ui.text(value, 16, color, true), Bento.XS);
        return tile;
    }

    private void addWithTopFixed(LinearLayout parent, View child, int top, int width, int height) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width < 0 ? width : ui.dp(width), ui.dp(height));
        params.topMargin = ui.dp(top);
        parent.addView(child, params);
    }

    private static String monthTitle(java.time.YearMonth month) {
        return capitalize(month.format(DateTimeFormatter.ofPattern("LLLL yyyy", RUSSIAN)));
    }

    private static String capitalize(String text) {
        return text.isEmpty() ? text : text.substring(0, 1).toUpperCase(RUSSIAN) + text.substring(1);
    }

    private EditText editText(String hint) {
        EditText input = new EditText(this);
        input.setId(View.generateViewId());
        input.setTextColor(ui.ink);
        input.setHintTextColor(ui.muted);
        input.setTextSize(16 * settings.textScale() / 100f);
        input.setHint(hint);
        input.setMinHeight(ui.dp(Bento.TARGET));
        input.setPadding(ui.dp(Bento.M), ui.dp(Bento.S), ui.dp(Bento.M), ui.dp(Bento.S));
        input.setBackground(ui.rounded(ui.surface, Bento.RADIUS, 0));
        return input;
    }

    private void watchText(EditText input, java.util.function.Consumer<String> listener) {
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {
                listener.accept(value.toString());
            }
            @Override public void afterTextChanged(Editable value) {}
        });
    }

    private BentoBottomSheet createSheet(String title) {
        closeSheetNow();
        BentoBottomSheet sheet = new BentoBottomSheet(ui, appSurface, settings.glass(), title);
        activeSheet = sheet;
        sheet.setOnDismissListener(dialog -> {
            if (activeSheet == sheet) activeSheet = null;
        });
        return sheet;
    }

    private void closeSheetNow() {
        BentoBottomSheet sheet = activeSheet;
        activeSheet = null;
        if (sheet != null) sheet.closeNow();
    }

    @SuppressWarnings("deprecation")
    private void haptic(View view, int variation) {
        if (!settings.get(Toggle.HAPTICS) || view == null) return;
        int feedback = android.view.HapticFeedbackConstants.VIRTUAL_KEY;
        if (Build.VERSION.SDK_INT >= 30 && variation != 0) {
            feedback = variation > 0 ? android.view.HapticFeedbackConstants.CONFIRM
                    : android.view.HapticFeedbackConstants.REJECT;
        } else if (variation == 0 && Build.VERSION.SDK_INT >= 27) {
            feedback = android.view.HapticFeedbackConstants.CLOCK_TICK;
        }
        view.performHapticFeedback(feedback);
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
        page.setPadding(ui.dp(Bento.L), 0, ui.dp(Bento.L), ui.dp(Bento.M));
        int source = tab;
        scroll.setOnScrollChangeListener((v, x, y, oldX, oldY) -> onTabScroll(source, y - oldY, y == 0));
        scroll.addView(page, new ScrollView.LayoutParams(-1, -2));
        return page;
    }

    private LinearLayout notice(String title, String body) {
        LinearLayout note = Bento.card(ui, false);
        note.addView(ui.text(title, 20, ui.ink, true));
        addWithTop(note, ui.text(body, 16, ui.muted, false), Bento.S);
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
        if (refreshing || loadingCache || changingStorage || destroyed) return;
        if (manual) {
            if (tab != SCHEDULE || isShowingOriginal()) return;
            if (refreshOverlay == null) {
                refreshOverlay = new NeuralRefreshOverlay(ui, appSurface, () -> startRefresh(true),
                        this::cancelRefreshRequest, () -> refreshOverlay = null);
                root.addView(refreshOverlay, new FrameLayout.LayoutParams(-1, -1));
            }
            if (!refreshOverlay.start()) return;
        }
        rememberScroll();
        refreshSummary = null;
        networkProblem = ScheduleBackground.networkProblem(this);
        if (!ScheduleBackground.mayUseNetwork(this)) {
            if (manual) {
                updateProblem = networkProblem == null ? "Не удалось подключиться к сайту колледжа." : networkProblem;
                refreshOverlay.error(updateProblem);
                haptic(refreshOverlay, -1);
                updateStatus();
            } else {
                rerenderData();
            }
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
        boolean archiveChanged = archive != null && !sameArchive(archive);
        boolean changed = archiveChanged || (update != null && !update.changedDates.isEmpty());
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
            if (!request.cancelled && failure == null && update != null && update.complete) {
                refreshSummary = changed ? "Расписание обновлено" : "Изменений нет";
                if (refreshOverlay != null) refreshOverlay.complete(changed);
            } else if (!request.cancelled) {
                String detail = updateProblem == null ? "Не удалось завершить обновление." : updateProblem;
                if (refreshOverlay != null) {
                    refreshOverlay.error(detail);
                    haptic(refreshOverlay, -1);
                }
            } else {
                refreshSummary = "Проверка отменена";
            }
            if (!archiveChanged) {
                updateStatus();
                return;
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

    private void cancelManualRefresh() {
        if (refreshOverlay != null) refreshOverlay.closeImmediately();
        else cancelRefreshRequest();
    }

    private void cancelRefreshRequest() {
        if (refreshRequest != null && refreshRequest.manual) refreshRequest.cancel();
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
        if (refreshOverlay != null) updateStatus();
        else rerenderData();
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
        if (tab == SETTINGS && settingsPage == 4 && activeSheet != null && activeSheet == settingsPanel) {
            activeSheet.body.removeAllViews();
            addSettingsOptions(activeSheet.body);
        }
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
        private boolean calendarSwipe;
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
            return false;
        }

        // Tab buttons and the Refresh button provide accessible alternatives to the gestures.
        @android.annotation.SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent event) {
            float dx = event.getRawX() - startX;
            float dy = event.getRawY() - startY;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    return canPage || canPull;
                case MotionEvent.ACTION_MOVE:
                    detectGesture(event);
                    if (pulling && !refreshing) updatePull(dy);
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
            canPage = activeSheet == null && !isShowingOriginal();
            calendarSwipe = false;
            if (tab == SCHEDULE && weekViewport != null && weekViewport.isShown()
                    && (weekViewport.canScrollHorizontally(1) || weekViewport.canScrollHorizontally(-1))) {
                android.graphics.Rect bounds = new android.graphics.Rect();
                weekViewport.getGlobalVisibleRect(bounds);
                calendarSwipe = bounds.contains((int) startX, (int) startY);
            }
            canPull = canPage && tab == SCHEDULE && scroll != null && !scroll.canScrollVertically(-1)
                    && !refreshing && !loadingCache && !changingStorage;
        }

        private boolean detectGesture(MotionEvent event) {
            if (pulling || swipingTab) return true;
            float dx = Math.abs(event.getRawX() - startX);
            float dy = event.getRawY() - startY;
            if (dx > slop && dx > 1.2f * Math.abs(dy)) {
                swipingTab = canPage && !calendarSwipe;
                canPull = false;
            } else if (Math.abs(dy) > slop && Math.abs(dy) > 1.2f * dx) {
                pulling = canPull && dy > 0;
                canPage = false;
                canPull = false;
                if (pulling) updatePull(dy);
            }
            return pulling || swipingTab;
        }

        private boolean refreshThreshold;

        void cancelGesture() {
            if (pulling) pullIndicator.setVisibility(View.GONE);
            canPage = false;
            canPull = false;
            swipingTab = false;
            pulling = false;
            refreshThreshold = false;
        }

        private void updatePull(float distance) {
            pullIndicator.setVisibility(View.VISIBLE);
            pullIndicator.setTranslationY(Math.min(ui.dp(36), Math.max(0, distance - slop) * .5f));
            pullIndicator.setAlpha(Math.min(1f, Math.max(.15f, distance / ui.dp(68))));
            boolean crossed = distance >= ui.dp(68);
            if (crossed && !refreshThreshold) haptic(this, 1);
            refreshThreshold = crossed;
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
        ScheduleRepository.Day document = archiveOriginalDate == null ? currentDay() : findDay(archiveOriginalDate);
        boolean keepOriginal = original != null && originalFormat != null && document != null
                && ("PDF".equals(originalFormat) ? document.pdf != null : document.png != null);
        if (!(keepOriginal && archiveOriginalDate == null)) dirtyTabs[SCHEDULE] = true;
        if (!(keepOriginal && archiveOriginalDate != null)) dirtyTabs[ARCHIVE] = true;
        if (tab != SETTINGS && dirtyTabs[tab]) render(motion);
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
        if (!pickedDate && (currentDay() == null || (!keepDate && originalFormat == null))) {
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
                if (archiveOriginalDate == null) {
                    originalFormat = null;
                    originalViewport = null;
                    originalPage = 0;
                }
                pickedDate = false;
                settings.setSelectedDate(null);
            }
        }
        loadTable();
    }

    private void openDay(LocalDate date) {
        LocalDate previous = selectedDay == null ? LocalDate.now(COLLEGE_ZONE) : selectedDay;
        boolean changedDate = !date.equals(previous);
        dateDirection = Integer.signum(date.compareTo(previous));
        boolean viewerOpen = isShowingOriginal();
        boolean pickedTodayWithoutDocument = selectedDay == null;
        selectedDay = date;
        pickedDate = true;
        settings.setSelectedDate(date.toString());
        if (tab == SCHEDULE && !changedDate && !viewerOpen && !pickedTodayWithoutDocument) return;
        haptic(content, 0);
        rememberScroll();
        if (changedDate) {
            animateNextCards = true;
            showCompleted = false;
            scheduleGroupExpanded = false;
            scheduleGroupScroll = 0;
            expandedLessonKey = null;
            scrollPositions[SCHEDULE] = 0;
            dockHidden[SCHEDULE] = false;
        }
        if (original != null) {
            original.close();
            original = null;
        }
        if (originalFormat != null) dirtyTabs[archiveOriginalDate == null ? SCHEDULE : ARCHIVE] = true;
        archiveOriginalDate = null;
        originalFormat = null;
        originalPage = 0;
        originalViewport = null;
        loadTable();
        Motion motion = changedDate ? Motion.DATE : null;
        if (tab == SCHEDULE) {
            updateDock(false);
            render(motion);
        } else {
            dirtyTabs[SCHEDULE] = true;
            showTab(SCHEDULE, motion);
        }
    }

    private ScheduleRepository.Day currentDay() {
        return findDay(selectedDay);
    }

    private ScheduleRepository.Day findDay(LocalDate date) {
        for (ScheduleRepository.Day day : days) {
            if (day.date.equals(date)) return day;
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
