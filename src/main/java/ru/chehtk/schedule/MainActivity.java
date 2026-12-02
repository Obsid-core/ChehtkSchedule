package ru.chehtk.schedule;

import android.animation.ObjectAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static ru.chehtk.schedule.ScheduleUi.Icon;

public final class MainActivity extends Activity {
    private static final int SCHEDULE = 0, ARCHIVE = 1, SETTINGS = 2;
    private static final Locale RUSSIAN = Locale.forLanguageTag("ru-RU");
    private static final ZoneId COLLEGE_ZONE = ZoneId.of("Europe/Moscow");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMMM", RUSSIAN);
    private static final DateTimeFormatter FULL_DATE = DateTimeFormatter.ofPattern("d MMMM yyyy", RUSSIAN);
    private static final DateTimeFormatter WEEKDAY = DateTimeFormatter.ofPattern("EEEE", RUSSIAN);
    private static final DateTimeFormatter CHECKED = DateTimeFormatter.ofPattern("d MMM, HH:mm", RUSSIAN)
            .withZone(COLLEGE_ZONE);

    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final ExecutorService parsing = Executors.newSingleThreadExecutor();
    private final ExecutorService viewer = Executors.newSingleThreadExecutor();
    private final ExecutorService appUpdateWorker = Executors.newSingleThreadExecutor();
    private final Map<String, ScheduleExtractor.Result> parsed = new LinkedHashMap<>();
    private final Set<String> pendingParsing = new HashSet<>();
    private final int[] scrollPositions = new int[3];
    private SharedPreferences prefs;
    private ScheduleRepository repository;
    private ScheduleExtractor extractor;
    private List<ScheduleRepository.Day> days = Collections.emptyList();
    private LocalDate selectedDay;
    private boolean pickedDate;
    private String selectedGroup;
    private int mode;
    private int palette;
    private int tab;
    private boolean refreshing;
    private boolean loadingCache = true;
    private boolean destroyed;
    private long lastChecked;
    private String updateProblem;
    private String failedParsingKey;
    private String originalFormat;
    private int originalPage;
    private Bundle originalViewport;
    private ScheduleUi ui;
    private FrameLayout content;
    private ScheduleUi.GlassNavigation navigation;
    private ScrollView scroll;
    private boolean scrollHasData;
    private ScheduleOriginalView original;
    private Icon refreshIcon;
    private ObjectAnimator refreshAnimation;
    private boolean checkingAppUpdate;
    private GitHubUpdates.Result appUpdateResult;
    private TextView appUpdateButton;
    private TextView appUpdateStatus;
    private TextView appUpdateLink;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("schedule_ui", MODE_PRIVATE);
        mode = prefs.getInt("mode", 0);
        palette = prefs.getInt("palette", 0);
        selectedGroup = prefs.getString("group", null);
        if (state != null) {
            tab = state.getInt("tab");
            String savedDate = state.getString("day");
            if (savedDate != null) selectedDay = LocalDate.parse(savedDate);
            pickedDate = state.getBoolean("pickedDate");
            int[] savedScroll = state.getIntArray("scroll");
            if (savedScroll != null) System.arraycopy(savedScroll, 0, scrollPositions, 0, scrollPositions.length);
            originalFormat = state.getString("original");
            originalPage = state.getInt("originalPage");
            originalViewport = state.getBundle("originalViewport");
        }
        repository = new ScheduleRepository(getApplicationContext());
        extractor = new ScheduleExtractor(getApplicationContext());
        makeShell();
        render(false);
        network.execute(() -> {
            List<ScheduleRepository.Day> cached;
            try {
                cached = repository.load();
            } catch (Exception failure) {
                cached = Collections.emptyList();
            }
            long checked = repository.lastChecked();
            List<ScheduleRepository.Day> initial = cached;
            runOnUiThread(() -> {
                if (destroyed) return;
                loadingCache = false;
                lastChecked = checked;
                applyDays(initial);
                startRefresh(false);
            });
        });
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        rememberScroll();
        rememberOriginal();
        state.putInt("tab", tab);
        if (selectedDay != null) state.putString("day", selectedDay.toString());
        state.putBoolean("pickedDate", pickedDate);
        state.putIntArray("scroll", scrollPositions.clone());
        state.putString("original", originalFormat);
        state.putInt("originalPage", originalPage);
        state.putBundle("originalViewport", originalViewport);
        super.onSaveInstanceState(state);
    }

    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        rememberScroll();
        rememberOriginal();
        makeShell();
        render(false);
    }

    @Override protected void onDestroy() {
        destroyed = true;
        if (refreshAnimation != null) refreshAnimation.cancel();
        if (original != null) original.close();
        network.shutdownNow();
        parsing.shutdownNow();
        viewer.shutdownNow();
        appUpdateWorker.shutdownNow();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (originalFormat != null) {
            leaveOriginal();
        } else if (tab != SCHEDULE) {
            switchTab(SCHEDULE);
        } else {
            super.onBackPressed();
        }
    }

    private void makeShell() {
        ui = new ScheduleUi(this, mode, palette);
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

        LinearLayout shell = column();
        shell.setBackgroundColor(ui.background);
        shell.setClipChildren(false);
        shell.setClipToPadding(false);
        shell.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                Insets edges = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(edges.left, edges.top, edges.right, edges.bottom);
            } else {
                view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
        content = new FrameLayout(this);
        shell.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        navigation = new ScheduleUi.GlassNavigation(ui, tab, this::switchTab);
        LinearLayout.LayoutParams navParams = new LinearLayout.LayoutParams(-1, -2);
        navParams.setMargins(ui.dp(15), ui.dp(6), ui.dp(15), ui.dp(8));
        shell.addView(navigation, navParams);
        setContentView(shell);
        shell.requestApplyInsets();
    }

    private void switchTab(int nextTab) {
        if (tab == nextTab && originalFormat == null) return;
        rememberScroll();
        originalFormat = null;
        originalPage = 0;
        originalViewport = null;
        tab = nextTab;
        navigation.select(tab);
        render(true);
    }

    private void rememberScroll() {
        if (scroll != null && scrollHasData && scroll.isLaidOut()) {
            scrollPositions[tab] = scroll.getScrollY();
        }
    }

    private void rememberOriginal() {
        if (original != null) {
            originalPage = original.currentPage();
            originalViewport = original.viewport();
        }
    }

    private void render(boolean animate) {
        if (original != null) {
            original.close();
            original = null;
        }
        if (refreshAnimation != null) refreshAnimation.cancel();
        refreshAnimation = null;
        refreshIcon = null;
        appUpdateButton = null;
        appUpdateStatus = null;
        appUpdateLink = null;
        scroll = null;
        scrollHasData = false;
        content.removeAllViews();
        LinearLayout screen = column();
        content.addView(screen, new FrameLayout.LayoutParams(-1, -1));
        ScheduleRepository.Day day = currentDay();
        if (tab == SCHEDULE && originalFormat != null && day != null) {
            File source = "PDF".equals(originalFormat) ? day.pdf : day.png;
            if (source != null) addOriginal(screen, day, source);
            else originalFormat = null;
        }
        if (originalFormat == null || tab != SCHEDULE || day == null) {
            if (tab == SCHEDULE) {
                addHeader(screen, "Расписание", null, Icon.REFRESH, "Обновить расписание", this::refresh);
                syncRefreshAnimation();
                addSchedule(screen, day);
            } else if (tab == ARCHIVE) {
                addHeader(screen, "Архив", null, -1, null, null);
                addArchive(screen);
            } else {
                addHeader(screen, "Настройки", null, -1, null, null);
                addSettings(screen);
            }
            if (scroll != null) {
                ScrollView destination = scroll;
                int offset = scrollPositions[tab];
                destination.post(() -> destination.scrollTo(0, offset));
            }
        }
        if (animate) {
            screen.setAlpha(.65f);
            screen.setTranslationY(ui.dp(7));
            screen.animate().alpha(1f).translationY(0).setDuration(210).setInterpolator(ScheduleUi.EASE).start();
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
        if (type == Icon.REFRESH) refreshIcon = icon;
        return button;
    }

    private void addSchedule(LinearLayout screen, ScheduleRepository.Day day) {
        FrameLayout sheet = new FrameLayout(this);
        screen.addView(sheet, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout page = scrolling(sheet);
        if (day == null) {
            String title = loadingCache || refreshing ? "Загрузка расписания…" : "Расписание ещё не загружено";
            String body = loadingCache || refreshing ? "Проверяем публикации колледжа."
                    : updateProblem == null ? "Нажмите кнопку обновления." : updateProblem;
            page.addView(notice(title, body));
            return;
        }

        ScheduleExtractor.Result table = parsed.get(revision(day));
        String group = table == null ? selectedGroup : resolvedGroup(table);
        page.addView(scheduleControls(day, table, group));
        addWithTop(page, updateStatus(), 9);
        addWithTop(page, originals(day), 12);

        if (table == null) {
            boolean failed = revision(day).equals(failedParsingKey);
            String title = failed ? "Таблицу не удалось прочитать" : "Готовим таблицу…";
            String body = failed ? "Откройте оригинал расписания." : "Обрабатываем сохранённое расписание.";
            addWithTop(page, notice(title, body), 12);
            return;
        }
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
            addWithTop(page, notice("Нет строк для этой группы", "Проверьте выбранную группу или откройте оригинал."), 12);
            return;
        }
        showTable(sheet, page, rows);
    }

    private LinearLayout scheduleControls(ScheduleRepository.Day day, ScheduleExtractor.Result table, String group) {
        LinearLayout controls = new LinearLayout(this);
        controls.setBaselineAligned(false);
        String weekday = WEEKDAY.format(day.date);
        String capitalized = weekday.substring(0, 1).toUpperCase(RUSSIAN) + weekday.substring(1);
        String dateTitle = day.date.getYear() == LocalDate.now(COLLEGE_ZONE).getYear()
                ? DATE.format(day.date) : FULL_DATE.format(day.date);
        LinearLayout date = selector(capitalized, dateTitle, days.size() > 1, this::chooseDate);
        boolean anotherGroupAvailable = table != null && !table.groups.isEmpty()
                && (table.groups.size() > 1 || (group != null && !table.groups.containsKey(group)));
        LinearLayout groups = selector("Группа", group == null ? "—" : group,
                anotherGroupAvailable, () -> chooseGroup(table));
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

    private LinearLayout selector(String label, String value, boolean selectable, Runnable action) {
        LinearLayout box = new LinearLayout(this);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setMinimumHeight(ui.dp(65));
        box.setPadding(ui.dp(12), ui.dp(9), ui.dp(9), ui.dp(9));
        box.setBackground(selectable ? ui.clickable(ui.surface, 19, ui.stroke) : ui.rounded(ui.surface, 19, ui.stroke));
        LinearLayout text = column();
        text.addView(ui.text(label, 12, ui.muted, false));
        TextView selected = ui.text(value, 16, ui.ink, true);
        selected.setMaxLines(2);
        selected.setEllipsize(TextUtils.TruncateAt.END);
        addWithTop(text, selected, 4);
        box.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        if (selectable) {
            box.addView(new Icon(ui, Icon.DOWN, ui.accent), new LinearLayout.LayoutParams(ui.dp(20), ui.dp(23)));
            box.setFocusable(true);
            box.setOnClickListener(v -> action.run());
            box.setContentDescription(label + ", " + value + ". Выбрать");
        }
        return box;
    }

    private View updateStatus() {
        String text;
        if (refreshing) text = "Проверяем обновления…";
        else if (lastChecked > 0) text = "Последнее обновление · " + CHECKED.format(Instant.ofEpochMilli(lastChecked));
        else text = "Сохранённое расписание";
        LinearLayout block = column();
        TextView checked = ui.text(text, 12, ui.muted, false);
        checked.setPadding(ui.dp(3), 0, ui.dp(3), 0);
        block.addView(checked);
        if (updateProblem != null && !refreshing) {
            TextView detail = ui.text(updateProblem, 13, ui.warning, false);
            detail.setPadding(ui.dp(3), 0, ui.dp(3), 0);
            addWithTop(block, detail, 4);
        }
        return block;
    }

    private View originals(ScheduleRepository.Day day) {
        LinearLayout formats = new LinearLayout(this);
        formats.setGravity(Gravity.CENTER_VERTICAL);
        Icon icon = new Icon(ui, Icon.FILE, ui.muted);
        formats.addView(icon, new LinearLayout.LayoutParams(ui.dp(25), ui.dp(24)));
        TextView label = ui.text("Оригинал", 14, ui.muted, true);
        label.setPadding(ui.dp(5), 0, 0, 0);
        formats.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        if (day.pdf != null) addFormat(formats, "PDF");
        if (day.png != null) addFormat(formats, "PNG");
        return formats;
    }

    private void addFormat(LinearLayout formats, String format) {
        TextView button = ui.button(format, true, () -> {
            rememberScroll();
            originalFormat = format;
            originalPage = 0;
            originalViewport = null;
            render(true);
        });
        button.setContentDescription("Открыть оригинал " + format);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.leftMargin = ui.dp(6);
        formats.addView(button, params);
    }

    private void addOriginal(LinearLayout screen, ScheduleRepository.Day day, File file) {
        addHeader(screen, "Оригинал", FULL_DATE.format(day.date) + " · " + originalFormat,
                Icon.LEFT, "Вернуться к таблице", this::leaveOriginal);
        original = new ScheduleOriginalView(ui, file, "PDF".equals(originalFormat), viewer,
                originalPage, originalViewport);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, 0, 1);
        params.setMargins(ui.dp(15), 0, ui.dp(15), ui.dp(5));
        screen.addView(original, params);
    }

    private void leaveOriginal() {
        originalFormat = null;
        originalPage = 0;
        originalViewport = null;
        render(true);
    }

    private void showTable(FrameLayout sheet, LinearLayout page, List<ScheduleExtractor.Lesson> rows) {
        scrollHasData = true;
        LinearLayout table = column();
        table.setBackground(ui.rounded(ui.surface, 19, ui.stroke));
        table.setClipToOutline(true);
        table.addView(tableHeader());
        for (int i = 0; i < rows.size(); i++) {
            View separator = new View(this);
            separator.setBackgroundColor(ui.stroke);
            table.addView(separator, new LinearLayout.LayoutParams(-1, Math.max(1, ui.dp(1))));
            ScheduleExtractor.Lesson lesson = rows.get(i);
            if (lesson.merged) {
                LinearLayout note = new LinearLayout(this);
                if (ui.stackedTable) note.setOrientation(LinearLayout.VERTICAL);
                note.setGravity(Gravity.CENTER_VERTICAL);
                note.setBackgroundColor(ui.soft);
                note.setPadding(ui.dp(10), ui.dp(9), ui.dp(10), ui.dp(9));
                note.setMinimumHeight(ui.dp(41));
                TextView text = ui.text(lesson.subject, 14, ui.accent, true);
                note.addView(text, ui.stackedTable ? new LinearLayout.LayoutParams(-1, -2)
                        : new LinearLayout.LayoutParams(0, -2, 1));
                String extra = lesson.time.isEmpty() ? lesson.room : lesson.time;
                if (!extra.isEmpty()) {
                    TextView detail = ui.text(extra, 12, ui.accent, false);
                    if (ui.stackedTable) {
                        addWithTop(note, detail, 3);
                    } else {
                        detail.setPadding(ui.dp(8), 0, 0, 0);
                        note.addView(detail);
                    }
                }
                table.addView(note);
            } else if (ui.stackedTable) {
                table.addView(stackedLesson(lesson, i % 2 == 1));
            } else {
                table.addView(tableRow(lesson.number, lesson.time, lesson.subject, lesson.room, false, i % 2 == 1));
            }
        }
        addWithTop(page, table, 12);

        LinearLayout sticky = tableHeader();
        sticky.setBackground(ui.rounded(ui.tint, 13, ui.stroke));
        sticky.setVisibility(View.INVISIBLE);
        sticky.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        FrameLayout.LayoutParams stickyParams = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        stickyParams.setMargins(ui.dp(15), 0, ui.dp(15), 0);
        sheet.addView(sticky, stickyParams);
        ScrollView tableScroll = scroll;
        tableScroll.setOnScrollChangeListener((view, x, y, oldX, oldY) -> {
            boolean dock = y >= table.getTop() && y < table.getBottom() - sticky.getHeight();
            sticky.setVisibility(dock ? View.VISIBLE : View.INVISIBLE);
        });
    }

    private LinearLayout tableHeader() {
        if (ui.stackedTable) {
            LinearLayout header = column();
            header.setBackgroundColor(ui.tint);
            header.setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(8));
            TextView title = ui.text("Занятия", 14, ui.accent, true);
            markHeading(title);
            header.addView(title);
            return header;
        }
        return tableRow("№", "Время", "Предмет", "Каб.", true, false);
    }

    private LinearLayout stackedLesson(ScheduleExtractor.Lesson lesson, boolean striped) {
        LinearLayout row = column();
        row.setBackgroundColor(striped ? ui.soft : ui.surface);
        row.setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(8));
        row.addView(ui.text(lesson.subject.isEmpty() ? "—" : lesson.subject, 14, ui.ink, true));
        String number = lesson.number.isEmpty() ? "" : "№ " + lesson.number;
        String time = lesson.time.replaceFirst("(?<=\\d)[ \\u00a0]*[–—-][ \\u00a0]*(?=\\d)", " – ");
        String timing = number.isEmpty() || time.isEmpty() ? number + time : number + " · " + time;
        if (!timing.isEmpty()) addWithTop(row, ui.text(timing, 12, ui.muted, false), 4);
        if (!lesson.room.isEmpty()) addWithTop(row, ui.text("Каб. " + lesson.room, 12, ui.muted, false), 3);
        return row;
    }

    private LinearLayout tableRow(String number, String time, String subject, String room,
                                  boolean heading, boolean striped) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(ui.dp(heading ? 38 : 54));
        row.setPadding(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(6));
        row.setBackgroundColor(heading ? ui.tint : striped ? ui.soft : ui.surface);
        int textColor = heading ? ui.accent : ui.ink;
        TextView num = ui.text(number.isEmpty() ? "—" : number, 13, textColor, heading);
        num.setGravity(Gravity.CENTER);
        row.addView(num, new LinearLayout.LayoutParams(ui.numberColumnWidth, -2));
        String displayedTime = heading ? time : time.replaceFirst("(?<=\\d)[ \\u00a0]*[–—-][ \\u00a0]*(?=\\d)", " –\n");
        TextView clock = ui.text(displayedTime.isEmpty() ? "—" : displayedTime, 12, heading ? textColor : ui.muted, heading);
        clock.setGravity(Gravity.CENTER);
        row.addView(clock, new LinearLayout.LayoutParams(ui.timeColumnWidth, -2));
        TextView subjectView = ui.text(subject.isEmpty() ? "—" : subject, 14, textColor, true);
        subjectView.setPadding(ui.dp(5), 0, ui.dp(5), 0);
        row.addView(subjectView, new LinearLayout.LayoutParams(0, -2, 1));
        TextView roomView = ui.text(room.isEmpty() ? "—" : room, 12, heading ? textColor : ui.muted, heading);
        roomView.setGravity(Gravity.CENTER);
        row.addView(roomView, new LinearLayout.LayoutParams(ui.roomColumnWidth, -2));
        if (heading) markHeading(row);
        return row;
    }

    private void chooseDate() {
        List<ScheduleRepository.Day> offeredDays = new ArrayList<>(days);
        String[] dates = new String[offeredDays.size()];
        int current = -1;
        for (int i = 0; i < offeredDays.size(); i++) {
            LocalDate date = offeredDays.get(i).date;
            dates[i] = FULL_DATE.format(date) + " · " + WEEKDAY.format(date);
            if (date.equals(selectedDay)) current = i;
        }
        new AlertDialog.Builder(this, dialogTheme()).setTitle("Дата расписания")
                .setSingleChoiceItems(dates, current, (dialog, option) -> {
                    dialog.dismiss();
                    openDay(offeredDays.get(option).date);
                }).setNegativeButton("Отмена", null).show();
    }

    private void chooseGroup(ScheduleExtractor.Result table) {
        List<String> groups = new ArrayList<>(table.groups.keySet());
        new AlertDialog.Builder(this, dialogTheme()).setTitle("Группа")
                .setSingleChoiceItems(groups.toArray(new String[0]), groups.indexOf(resolvedGroup(table)), (dialog, option) -> {
                    dialog.dismiss();
                    selectedGroup = groups.get(option);
                    prefs.edit().putString("group", selectedGroup).apply();
                    scrollPositions[SCHEDULE] = 0;
                    render(false);
                }).setNegativeButton("Отмена", null).show();
    }

    private int dialogTheme() {
        return ui.dark ? android.R.style.Theme_Material_Dialog_Alert : android.R.style.Theme_Material_Light_Dialog_Alert;
    }

    private void addArchive(LinearLayout screen) {
        FrameLayout sheet = new FrameLayout(this);
        screen.addView(sheet, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout box = scrolling(sheet);
        if (days.isEmpty()) {
            box.addView(notice(loadingCache || refreshing ? "Загрузка расписания…" : "Архив пока пуст",
                    "Скачанные дни можно открыть здесь без интернета."));
            return;
        }
        scrollHasData = true;
        for (ScheduleRepository.Day day : days) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(ui.dp(13), ui.dp(12), ui.dp(11), ui.dp(12));
            row.setMinimumHeight(ui.dp(72));
            row.setBackground(ui.clickable(ui.surface, 19, ui.stroke));
            row.setFocusable(true);
            row.setOnClickListener(view -> openDay(day.date));
            Icon calendar = new Icon(ui, Icon.CALENDAR, ui.accent);
            calendar.setBackground(ui.rounded(ui.tint, 14, 0));
            row.addView(calendar, squareParams(ui.dp(44), 0, 12));
            LinearLayout details = column();
            details.addView(ui.text(FULL_DATE.format(day.date), 16, ui.ink, true));
            addWithTop(details, ui.text(WEEKDAY.format(day.date), 13, ui.muted, false), 4);
            row.addView(details, new LinearLayout.LayoutParams(0, -2, 1));
            String format = day.pdf != null && day.png != null ? "PDF · PNG" : day.pdf != null ? "PDF" : "PNG";
            row.addView(ui.text(format, 11, ui.accent, true));
            row.addView(new Icon(ui, Icon.RIGHT, ui.accent), squareParams(ui.dp(22), 6, 0));
            addWithTop(box, row, box.getChildCount() == 0 ? 0 : 7);
        }
    }

    private void addSettings(LinearLayout screen) {
        FrameLayout sheet = new FrameLayout(this);
        screen.addView(sheet, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout box = scrolling(sheet);
        scrollHasData = true;
        box.addView(settingsHeader("Тема"));
        LinearLayout themes = column();
        for (int i = 0; i < ScheduleUi.MODES.length; i++) {
            final int choice = i;
            addWithTop(themes, settingRow(ScheduleUi.MODES[i], i == mode, 0, () -> {
                if (mode == choice) return;
                mode = choice;
                saveTheme();
            }), i == 0 ? 0 : 5);
        }
        addWithTop(box, themes, 9);
        addWithTop(box, settingsHeader("Палитра"), 19);
        LinearLayout palettes = column();
        for (int i = 0; i < ScheduleUi.PALETTES.length; i++) {
            final int choice = i;
            addWithTop(palettes, settingRow(ScheduleUi.PALETTES[i], i == palette, ScheduleUi.SWATCHES[i], () -> {
                if (palette == choice) return;
                palette = choice;
                saveTheme();
            }), i == 0 ? 0 : 5);
        }
        addWithTop(box, palettes, 9);
        addWithTop(box, settingsHeader("Приложение"), 19);
        addWithTop(box, ui.text("Версия " + BuildConfig.VERSION_NAME, 14, ui.muted, false), 8);
        appUpdateButton = ui.button("Проверить обновления", true, this::checkAppUpdates);
        addWithTop(box, appUpdateButton, 8);
        appUpdateStatus = ui.text("", 14, ui.muted, false);
        appUpdateStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        addWithTop(box, appUpdateStatus, 8);
        appUpdateLink = ui.button("Открыть выпуск на GitHub", false, this::openAppUpdate);
        addWithTop(box, appUpdateLink, 8);
        showAppUpdateResult();
    }

    private void checkAppUpdates() {
        if (checkingAppUpdate) return;
        if (BuildConfig.UPDATE_REPOSITORY.isEmpty()) {
            appUpdateResult = new GitHubUpdates.Result(GitHubUpdates.Status.UNCONFIGURED);
            showAppUpdateResult();
            return;
        }
        checkingAppUpdate = true;
        appUpdateResult = null;
        showAppUpdateResult();
        appUpdateWorker.execute(() -> {
            GitHubUpdates.Result result = GitHubUpdates.check(BuildConfig.UPDATE_REPOSITORY, BuildConfig.VERSION_NAME);
            runOnUiThread(() -> {
                if (destroyed || isFinishing()) return;
                checkingAppUpdate = false;
                appUpdateResult = result;
                showAppUpdateResult();
            });
        });
    }

    private void showAppUpdateResult() {
        if (tab != SETTINGS || appUpdateStatus == null) return;
        appUpdateButton.setEnabled(!checkingAppUpdate);
        appUpdateStatus.setVisibility(checkingAppUpdate || appUpdateResult != null ? View.VISIBLE : View.GONE);
        appUpdateLink.setVisibility(appUpdateResult != null && appUpdateResult.releaseUrl != null
                ? View.VISIBLE : View.GONE);
        if (checkingAppUpdate) {
            appUpdateStatus.setText("Проверяем обновления…");
        } else if (appUpdateResult != null) {
            appUpdateStatus.setText(switch (appUpdateResult.status) {
                case UNCONFIGURED -> "Проверка станет доступна после подключения репозитория GitHub.";
                case LATEST -> "Обновлений нет.";
                case UPDATE_AVAILABLE -> "Доступна версия " + appUpdateResult.version + ".";
                case RELEASE_UNAVAILABLE -> "Опубликованный выпуск на GitHub пока недоступен.";
                case RATE_LIMITED -> "GitHub ограничил число запросов. Попробуйте позже.";
                case UNSUPPORTED_VERSION -> "Не удалось сравнить номера версий. Тег выпуска должен иметь вид v1.2.0.";
                case CONNECTION_FAILED -> "Не удалось подключиться к GitHub. Проверьте интернет и повторите попытку.";
                case GITHUB_FAILED -> "Не удалось получить сведения об обновлении с GitHub.";
            });
        }
    }

    private void openAppUpdate() {
        if (appUpdateResult == null || appUpdateResult.releaseUrl == null) return;
        Intent open = new Intent(Intent.ACTION_VIEW, Uri.parse(appUpdateResult.releaseUrl));
        try {
            startActivity(open);
        } catch (ActivityNotFoundException unavailable) {
            appUpdateStatus.setText("На устройстве нет приложения для открытия ссылки GitHub.");
        }
    }

    private TextView settingsHeader(String label) {
        TextView heading = ui.text(label, 16, ui.ink, true);
        heading.setPadding(ui.dp(3), ui.dp(2), 0, 0);
        markHeading(heading);
        return heading;
    }

    private void markHeading(View heading) {
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
    }

    private View settingRow(String text, boolean selected, int swatch, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(ui.dp(49));
        row.setPadding(ui.dp(13), ui.dp(5), ui.dp(12), ui.dp(5));
        row.setBackground(ui.clickable(selected ? ui.tint : ui.surface, 15, ui.stroke));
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

    private void saveTheme() {
        prefs.edit().putInt("mode", mode).putInt("palette", palette).apply();
        rememberScroll();
        makeShell();
        render(true);
    }

    private LinearLayout scrolling(FrameLayout mount) {
        scroll = new ScrollView(this);
        scroll.setSmoothScrollingEnabled(true);
        scroll.setFillViewport(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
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

    private void refresh() {
        startRefresh(true);
    }

    private void startRefresh(boolean preserveScroll) {
        if (refreshing || loadingCache) return;
        refreshing = true;
        updateProblem = null;
        if (preserveScroll) rememberScroll();
        renderData();
        network.execute(() -> {
            try {
                ScheduleRepository.Update update = repository.refresh();
                long checked = repository.lastChecked();
                runOnUiThread(() -> {
                    if (destroyed) return;
                    refreshing = false;
                    lastChecked = checked;
                    if (!update.complete) updateProblem = "Часть файлов не удалось обновить.";
                    failedParsingKey = null;
                    rememberScroll();
                    applyDays(update.days);
                    renderData();
                });
            } catch (Exception failure) {
                runOnUiThread(() -> {
                    if (destroyed) return;
                    refreshing = false;
                    updateProblem = days.isEmpty()
                            ? "Не удалось получить расписание с сайта колледжа. Попробуйте обновить ещё раз."
                            : "Сайт недоступен. Показано сохранённое расписание.";
                    rerenderData();
                });
            }
        });
    }

    private void syncRefreshAnimation() {
        if (!refreshing || refreshIcon == null) return;
        refreshAnimation = ObjectAnimator.ofFloat(refreshIcon, View.ROTATION, 0f, 360f);
        refreshAnimation.setRepeatCount(ObjectAnimator.INFINITE);
        refreshAnimation.setDuration(1250);
        refreshAnimation.setInterpolator(new LinearInterpolator());
        refreshAnimation.start();
    }

    private void rerenderData() {
        rememberScroll();
        renderData();
    }

    private void renderData() {
        if (tab == SETTINGS || (original != null && currentDay() != null)) return;
        render(false);
    }

    private void applyDays(List<ScheduleRepository.Day> available) {
        days = available;
        if (currentDay() == null || (!pickedDate && originalFormat == null)) {
            LocalDate today = LocalDate.now(COLLEGE_ZONE);
            LocalDate closest = null;
            LocalDate latest = null;
            for (ScheduleRepository.Day day : days) {
                if (latest == null || day.date.isAfter(latest)) latest = day.date;
                if (!day.date.isBefore(today) && (closest == null || day.date.isBefore(closest))) closest = day.date;
            }
            LocalDate preferred = closest == null ? latest : closest;
            if (preferred != null && !preferred.equals(selectedDay)) {
                if (selectedDay != null) scrollPositions[SCHEDULE] = 0;
                selectedDay = preferred;
            }
        }
        loadTable();
    }

    private void openDay(LocalDate date) {
        rememberScroll();
        if (!date.equals(selectedDay)) scrollPositions[SCHEDULE] = 0;
        selectedDay = date;
        pickedDate = true;
        tab = SCHEDULE;
        originalFormat = null;
        originalPage = 0;
        originalViewport = null;
        navigation.select(tab);
        loadTable();
        render(true);
    }

    private ScheduleRepository.Day currentDay() {
        for (ScheduleRepository.Day day : days) {
            if (day.date.equals(selectedDay)) return day;
        }
        return null;
    }

    private String resolvedGroup(ScheduleExtractor.Result data) {
        if (selectedGroup != null) return selectedGroup;
        String first = null;
        int newestYear = -1;
        for (String group : data.groups.keySet()) {
            int year = groupYear(group);
            if (first == null || year > newestYear || (year == newestYear && group.compareTo(first) < 0)) {
                first = group;
                newestYear = year;
            }
        }
        return first;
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
                if (ready == null) {
                    failedParsingKey = key;
                } else {
                    parsed.put(key, ready);
                    if (parsed.size() > 25) parsed.remove(parsed.keySet().iterator().next());
                }
                ScheduleRepository.Day current = currentDay();
                if (current != null && key.equals(revision(current)) && tab == SCHEDULE) rerenderData();
            });
        });
    }

    private static String revision(ScheduleRepository.Day day) {
        return day.date + ":" + signature(day.pdf) + ":" + signature(day.png) + ":" + day.preferPng;
    }

    private static String signature(File file) {
        return file == null ? "-" : file.lastModified() + "@" + file.length();
    }
}
