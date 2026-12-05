package ru.chehtk.schedule;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;

import com.googlecode.tesseract.android.ResultIterator;
import com.googlecode.tesseract.android.TessBaseAPI;
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.text.PDFTextStripper;
import com.tom_roush.pdfbox.text.TextPosition;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ScheduleExtractor {
    private static final Pattern GROUP = Pattern.compile("(?<!\\d)(\\d{2,3}[а-яa-z]?)/(20\\d{2})(?!\\d)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern TIME = Pattern.compile("(?<!\\d)([01]?\\d|2[0-3])[.:,]([0-5]\\d)(?!\\d)");
    private static final Pattern OCR_TIME = Pattern.compile("^([01]?\\d|2[0-3])(?:[.:])?([0-5]\\d)[–-]([01]?\\d|2[0-3])(?:[.:])?([0-5]\\d)$");
    private static final Pattern NUMBER = Pattern.compile("[1-9]\\d?");
    private static final Pattern NUMBERED_ROOM = Pattern.compile("\\d{2,4}(?:/\\d{2,4})?");
    private static final String OCR_WARNING = "Расписание распознано с изображения. Сверьте важные данные с оригиналом.";
    private static final String EMPTY_WARNING = "Структуру таблицы распознать не удалось. Откройте оригинал расписания.";
    private static final String PARTIAL_WARNING = "Часть страниц не удалось распознать. Сверьте таблицу с оригиналом.";
    private static final String CACHED_PDF_WARNING =
            "Новое изображение не удалось прочитать. Показана таблица из сохранённого PDF.";

    private static final Object OCR_ASSETS_LOCK = new Object();
    private static final Pattern OCR_PENDING_FILE = Pattern.compile("(rus|eng)[0-9]+\\.part");

    private final Context context;

    public ScheduleExtractor(Context context) {
        this.context = context.getApplicationContext();
    }

    public static final class Lesson {
        private static final Pattern ONLINE_MARKER = Pattern.compile(
                "(?<![\\p{L}\\p{N}\\-])(?:он[ \\p{Pd}]*лайн|on[ \\p{Pd}]*line|дистанционно|дистант|дот)(?![\\p{L}\\p{N}\\-])",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

        enum Kind { REGULAR, ONLINE, LUNCH }

        public final String number;
        public final String time;
        public final String subject;
        public final String room;
        public final boolean merged;
        final Kind kind;

        Lesson(String number, String time, String subject, String room, boolean merged) {
            this.number = number;
            this.time = time;
            this.subject = subject;
            this.room = room;
            this.merged = merged;
            if (merged && "Обед".equalsIgnoreCase(subject)) kind = Kind.LUNCH;
            else if (!merged && (ONLINE_MARKER.matcher(subject).find() || ONLINE_MARKER.matcher(room).find()
                    || abbreviatedRemoteRoom(room))) {
                kind = Kind.ONLINE;
            } else {
                kind = Kind.REGULAR;
            }
        }

        boolean hasRoomDetails() {
            return !room.isEmpty() && !ONLINE_MARKER.matcher(room.trim()).matches() && !abbreviatedRemoteRoom(room);
        }

        private static boolean abbreviatedRemoteRoom(String room) {
            return "дист.".equalsIgnoreCase(room.trim());
        }
    }

    public static final class Result {
        public final Map<String, List<Lesson>> groups;
        public final String warning;

        Result(Map<String, List<Lesson>> groups, String warning) {
            Map<String, List<Lesson>> copy = new TreeMap<>();
            groups.forEach((name, lessons) -> copy.put(name, Collections.unmodifiableList(new ArrayList<>(lessons))));
            this.groups = Collections.unmodifiableMap(copy);
            this.warning = warning;
        }
    }

    public Result extract(File pdf, File png) throws IOException {
        return extract(pdf, png, false);
    }

    public Result extract(File pdf, File png, boolean preferPng) throws IOException {
        boolean tryPngFirst = preferPng && png != null && png.isFile();
        if (tryPngFirst) {
            Result result = readPngIfAvailable(png);
            if (result != null) return result;
        }
        if (pdf != null && pdf.isFile()) {
            try {
                Result result = readPdf(pdf, false);
                if (!result.groups.isEmpty()) return warnAboutCachedPdf(result, tryPngFirst);
            } catch (InterruptedIOException cancelled) {
                throw cancelled;
            } catch (IOException | RuntimeException | LinkageError ignored) {
                // A missing text layer or unsupported PDF must not hide a matching image.
            }
        }
        if (!tryPngFirst) {
            Result result = readPngIfAvailable(png);
            if (result != null) return result;
        }
        if (pdf != null && pdf.isFile()) {
            try {
                return warnAboutCachedPdf(readPdf(pdf, true), tryPngFirst);
            } catch (InterruptedIOException cancelled) {
                throw cancelled;
            } catch (IOException | RuntimeException | LinkageError ignored) {
                // Original view is the final fallback for a format we cannot parse.
            }
        }
        return new Result(Collections.emptyMap(), EMPTY_WARNING);
    }

    private Result readPngIfAvailable(File png) throws InterruptedIOException {
        if (png == null || !png.isFile()) return null;
        try {
            Result result = readPng(png);
            return result.groups.isEmpty() ? null : result;
        } catch (InterruptedIOException cancelled) {
            throw cancelled;
        } catch (IOException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    private static Result warnAboutCachedPdf(Result result, boolean imageFailed) {
        if (!imageFailed || result.groups.isEmpty()) return result;
        String warning = result.warning == null ? CACHED_PDF_WARNING : CACHED_PDF_WARNING + " " + result.warning;
        return new Result(result.groups, warning);
    }

    private Result readPdf(File file, boolean useOcr) throws IOException {
        if (!useOcr) PDFBoxResourceLoader.init(context);
        try (ParcelFileDescriptor descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
             PdfRenderer renderer = new PdfRenderer(descriptor);
             PDDocument document = useOcr ? null : PDDocument.load(file)) {
            Map<String, List<Lesson>> groups = new TreeMap<>();
            boolean unreadablePage = false;
            for (int pageIndex = 0; pageIndex < renderer.getPageCount(); pageIndex++) {
                checkInterrupted();
                try (PdfRenderer.Page page = renderer.openPage(pageIndex)) {
                    float scale = 2000f / Math.max(page.getWidth(), page.getHeight());
                    Bitmap bitmap = Bitmap.createBitmap(Math.round(page.getWidth() * scale),
                            Math.round(page.getHeight() * scale), Bitmap.Config.ARGB_8888);
                    try {
                        bitmap.eraseColor(Color.WHITE);
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                        Grid grid = Grid.detect(Raster.from(bitmap));
                        if (grid.bands.isEmpty()) {
                            unreadablePage = true;
                            continue;
                        }
                        if (useOcr) {
                            recognize(grid);
                        } else {
                            GlyphStripper stripper = new GlyphStripper(pageIndex + 1);
                            stripper.getText(document);
                            int rotation = Math.floorMod(document.getPage(pageIndex).getRotation(), 360);
                            float boxWidth = document.getPage(pageIndex).getCropBox().getWidth();
                            float boxHeight = document.getPage(pageIndex).getCropBox().getHeight();
                            if (rotation == 90 || rotation == 270) {
                                float swap = boxWidth;
                                boxWidth = boxHeight;
                                boxHeight = swap;
                            }
                            grid.fillText(stripper.glyphs, bitmap.getWidth() / boxWidth, bitmap.getHeight() / boxHeight);
                        }
                        Map<String, List<Lesson>> pageGroups = grid.toGroups();
                        if (pageGroups.isEmpty()) unreadablePage = true;
                        mergeGroups(groups, pageGroups);
                    } finally {
                        bitmap.recycle();
                    }
                }
            }
            String warning = groups.isEmpty() ? EMPTY_WARNING : useOcr ? OCR_WARNING : null;
            if (unreadablePage && !groups.isEmpty()) {
                warning = useOcr ? OCR_WARNING + " " + PARTIAL_WARNING : PARTIAL_WARNING;
            }
            return new Result(groups, warning);
        }
    }

    private Result readPng(File file) throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        if (options.outWidth < 1 || options.outHeight < 1) return new Result(Collections.emptyMap(), EMPTY_WARNING);
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 3200) options.inSampleSize *= 2;
        options.inJustDecodeBounds = false;
        Bitmap bitmap = BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        if (bitmap == null) return new Result(Collections.emptyMap(), EMPTY_WARNING);
        Grid grid;
        try {
            grid = Grid.detect(Raster.from(bitmap));
        } finally {
            bitmap.recycle();
        }
        if (!grid.bands.isEmpty()) recognize(grid);
        Map<String, List<Lesson>> groups = grid.toGroups();
        return new Result(groups, groups.isEmpty() ? EMPTY_WARNING : OCR_WARNING);
    }

    private static void mergeGroups(Map<String, List<Lesson>> into, Map<String, List<Lesson>> from) {
        from.forEach((name, lessons) -> into.computeIfAbsent(name, ignored -> new ArrayList<>()).addAll(lessons));
    }

    private static void checkInterrupted() throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
    }

    private static final class GlyphStripper extends PDFTextStripper {
        final List<Glyph> glyphs = new ArrayList<>();

        GlyphStripper(int page) throws IOException {
            setStartPage(page);
            setEndPage(page);
            setSortByPosition(true);
        }

        @Override
        protected void writeString(String text, List<TextPosition> positions) {
            for (TextPosition position : positions) {
                String unicode = position.getUnicode();
                if (unicode == null || unicode.isEmpty()) continue;
                float height = position.getHeight();
                glyphs.add(new Glyph(position.getX(), position.getY() - height / 2f, position.getWidth(),
                        height, position.getWidthOfSpace(), unicode));
            }
        }
    }

    private static final class Glyph {
        final float left, centerY, width, height, space;
        final String text;

        Glyph(float left, float centerY, float width, float height, float space, String text) {
            this.left = left;
            this.centerY = centerY;
            this.width = width;
            this.height = height;
            this.space = space;
            this.text = text;
        }
    }

    private static final class Raster {
        final int width, height;
        final int[] pixels;

        Raster(int width, int height, int[] pixels) {
            this.width = width;
            this.height = height;
            this.pixels = pixels;
        }

        static Raster from(Bitmap bitmap) {
            int width = bitmap.getWidth();
            int height = bitmap.getHeight();
            int[] pixels = new int[width * height];
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
            return new Raster(width, height, pixels);
        }

        boolean dark(int x, int y) {
            int color = pixels[y * width + x];
            int r = (color >>> 16) & 255;
            int g = (color >>> 8) & 255;
            int b = color & 255;
            return color >>> 24 >= 128 && r < 100 && g < 100 && b < 100;
        }

        boolean green(int x, int y) {
            int color = pixels[y * width + x];
            int green = (color >>> 8) & 255;
            return green >= 130 && green - ((color >>> 16) & 255) > 50 && green - (color & 255) > 50;
        }

        boolean orange(int x, int y) {
            int color = pixels[y * width + x];
            int r = (color >>> 16) & 255;
            int g = (color >>> 8) & 255;
            int b = color & 255;
            return r > 165 && r - g >= 13 && g - b >= 12;
        }
    }

    private static final class Cell {
        static final int TEXT = 0, GROUP = 1, NUMBER = 2, TIME = 3, ROOM = 4;
        final int left, top, right, bottom, kind;
        String text = "";

        Cell(int left, int top, int right, int bottom, int kind) {
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
            this.kind = kind;
        }
    }

    private static final class Row {
        final Cell number, time, subject, room;
        final boolean lunch, note;

        Row(Cell number, Cell time, Cell subject, Cell room, boolean lunch, boolean note) {
            this.number = number;
            this.time = time;
            this.subject = subject;
            this.room = room;
            this.lunch = lunch;
            this.note = note;
        }

        Lesson lesson() {
            if (subject.text.isEmpty()) return null;
            if (note) return new Lesson("", "", subject.text, "", true);
            if (lunch) return new Lesson("", timeRange(subject.text), "Обед", "", true);
            return new Lesson(number.text, timeRange(time.text), subject.text, room.text, false);
        }
    }

    private static final class GroupColumn {
        final Cell heading;
        final List<Row> rows = new ArrayList<>();

        GroupColumn(Cell heading) {
            this.heading = heading;
        }
    }

    private static final class Grid {
        final Raster raster;
        final List<GroupColumn> bands = new ArrayList<>();
        final List<Cell> cells = new ArrayList<>();

        Grid(Raster raster) {
            this.raster = raster;
        }

        static Grid detect(Raster raster) {
            Grid grid = new Grid(raster);
            List<int[]> headers = new ArrayList<>();
            int top = -1;
            for (int y = 0; y <= raster.height; y++) {
                int green = 0;
                if (y < raster.height) {
                    for (int x = 0; x < raster.width; x += 2) if (raster.green(x, y)) green += 2;
                }
                if (green > raster.width * 0.45f) {
                    if (top < 0) top = y;
                } else if (top >= 0) {
                    if (y - top >= 3) headers.add(new int[]{top, y});
                    top = -1;
                }
            }
            for (int block = 0; block < headers.size(); block++) {
                int next = block + 1 < headers.size() ? headers.get(block + 1)[0] : raster.height;
                grid.readBand(headers.get(block)[0], headers.get(block)[1], next);
            }
            return grid;
        }

        private void readBand(int headerTop, int headerBottom, int nextHeader) {
            int minGreen = raster.width - 1;
            int maxGreen = 0;
            for (int y = headerTop; y < headerBottom; y++) {
                for (int x = 0; x < raster.width; x++) {
                    if (!raster.green(x, y)) continue;
                    minGreen = Math.min(minGreen, x);
                    maxGreen = Math.max(maxGreen, x);
                }
            }
            int tolerance = Math.max(4, raster.width / 250);
            List<Integer> columns = verticalCuts(Math.max(0, minGreen - tolerance),
                    Math.min(raster.width, maxGreen + tolerance + 1), headerTop, headerBottom);
            if (columns.size() < 2) return;
            int groupStart = columns.get(0);
            List<Integer> timeColumns = verticalCuts(0, groupStart, headerTop, headerBottom);
            if (timeColumns.size() < 2) return;
            int timeLeft = timeColumns.get(0);
            int timeDivider = timeColumns.get(1);
            int rowEnd = Math.min(raster.height, nextHeader + 1);
            List<Integer> rowCuts = horizontalCuts(timeDivider + 2, groupStart - 1, headerBottom + 2, rowEnd);
            if (rowCuts.size() < 2) return;

            List<Cell> times = new ArrayList<>();
            List<Cell> numbers = new ArrayList<>();
            List<Boolean> lunches = new ArrayList<>();
            for (int row = 0; row + 1 < rowCuts.size(); row++) {
                int upper = rowCuts.get(row);
                int lower = rowCuts.get(row + 1);
                boolean lunch = isLunch(timeLeft, groupStart, upper, lower);
                lunches.add(lunch);
                numbers.add(lunch ? null : cell(timeLeft, upper, timeDivider, lower, Cell.NUMBER));
                times.add(lunch ? null : cell(timeDivider, upper, groupStart, lower, Cell.TIME));
            }

            for (int group = 0; group + 1 < columns.size(); group++) {
                int left = columns.get(group);
                int right = columns.get(group + 1);
                if (right - left < raster.width / 40) continue;
                GroupColumn column = new GroupColumn(cell(left, headerTop - 1, right, headerBottom, Cell.GROUP));
                bands.add(column);

                int bodyTop = rowCuts.get(0);
                int bodyBottom = rowCuts.get(rowCuts.size() - 1);
                List<Integer> cuts = horizontalCuts(left + 3, right - 3, bodyTop + 3, bodyBottom - 2);
                if (cuts.isEmpty()) {
                    column.rows.add(new Row(null, null, cell(left, bodyTop, right, bodyBottom, Cell.TEXT), null, false, true));
                    continue;
                }
                int room = roomDivider(left, right, headerBottom, bodyTop);
                int number = numberDivider(left, right, rowCuts, lunches);
                for (int row = 0; row < times.size(); row++) {
                    int upper = rowCuts.get(row);
                    int lower = rowCuts.get(row + 1);
                    int last = row;
                    while (last + 1 < times.size() && !hasCut(cuts, rowCuts.get(last + 1))) last++;
                    if (last > row) {
                        column.rows.add(new Row(null, null, cell(left, upper, right, rowCuts.get(last + 1), Cell.TEXT), null, false, true));
                        row = last;
                    } else if (lunches.get(row)) {
                        column.rows.add(new Row(null, null, cell(left, upper, right, lower, Cell.TEXT), null, true, false));
                    } else {
                        column.rows.add(new Row(numbers.get(row), times.get(row),
                                cell(number, upper, room, lower, Cell.TEXT), cell(room, upper, right, lower, Cell.ROOM), false, false));
                    }
                }
            }
        }

        private boolean hasCut(List<Integer> cuts, int position) {
            int tolerance = Math.max(2, raster.width / 900);
            return cuts.stream().anyMatch(cut -> Math.abs(cut - position) <= tolerance);
        }

        private Cell cell(int left, int top, int right, int bottom, int kind) {
            Cell cell = new Cell(left, top, right, bottom, kind);
            cells.add(cell);
            return cell;
        }

        private List<Integer> verticalCuts(int start, int end, int top, int bottom) {
            List<Integer> cuts = new ArrayList<>();
            if (start >= end || top >= bottom) return cuts;
            int first = -1;
            for (int x = start; x <= end; x++) {
                int dark = 0;
                if (x < end) for (int y = top; y < bottom; y++) if (raster.dark(x, y)) dark++;
                if (dark >= (bottom - top) * 0.78f) {
                    if (first < 0) first = x;
                } else if (first >= 0) {
                    cuts.add((first + x - 1) / 2);
                    first = -1;
                }
            }
            return cuts;
        }

        private List<Integer> horizontalCuts(int left, int right, int start, int end) {
            List<Integer> cuts = new ArrayList<>();
            if (right - left < 6 || start >= end) return cuts;
            int first = -1;
            for (int y = start; y <= end; y++) {
                int dark = 0;
                if (y < end) for (int x = left; x < right; x++) if (raster.dark(x, y)) dark++;
                if (dark >= (right - left) * 0.83f) {
                    if (first < 0) first = y;
                } else if (first >= 0) {
                    cuts.add((first + y - 1) / 2);
                    first = -1;
                }
            }
            return cuts;
        }

        private boolean isLunch(int left, int right, int upper, int lower) {
            int colored = 0;
            for (int x = left + 2; x < right - 2; x++) if (raster.orange(x, (upper + lower) / 2)) colored++;
            return colored > (right - left) * 0.45f;
        }

        private int roomDivider(int left, int right, int top, int bottom) {
            int width = right - left;
            List<Integer> roomCuts = verticalCuts(left + width * 62 / 100, left + width * 94 / 100, top + 2, bottom - 1);
            return roomCuts.isEmpty() ? left + width * 76 / 100 : roomCuts.get(0);
        }

        private int numberDivider(int left, int right, List<Integer> rows, List<Boolean> lunches) {
            int width = right - left;
            int best = left + width * 11 / 100;
            int bestHits = 0;
            for (int x = left + width * 5 / 100; x < left + width * 20 / 100; x++) {
                int hits = 0;
                for (int row = 0; row < lunches.size(); row++) {
                    if (lunches.get(row)) continue;
                    for (int y = rows.get(row) + 2; y < rows.get(row + 1) - 1; y++) if (raster.dark(x, y)) hits++;
                }
                if (hits > bestHits) {
                    best = x;
                    bestHits = hits;
                }
            }
            return best;
        }

        void fillText(List<Glyph> glyphs, float scaleX, float scaleY) {
            for (Cell cell : cells) {
                List<Glyph> selected = new ArrayList<>();
                for (Glyph glyph : glyphs) {
                    float x = (glyph.left + glyph.width / 2) * scaleX;
                    float y = glyph.centerY * scaleY;
                    if (x > cell.left && x < cell.right && y > cell.top && y < cell.bottom) selected.add(glyph);
                }
                selected.sort(Comparator.comparingDouble(glyph -> glyph.centerY));
                List<Glyph> line = new ArrayList<>();
                StringBuilder value = new StringBuilder();
                for (Glyph glyph : selected) {
                    if (!line.isEmpty() && Math.abs(glyph.centerY - line.get(0).centerY) > Math.max(1.0, glyph.height * 0.55f)) {
                        appendLine(value, line);
                        line.clear();
                    }
                    line.add(glyph);
                }
                appendLine(value, line);
                cell.text = clean(value.toString());
            }
        }

        private static void appendLine(StringBuilder value, List<Glyph> line) {
            if (line.isEmpty()) return;
            if (value.length() > 0) value.append(' ');
            line.sort(Comparator.comparingDouble(glyph -> glyph.left));
            Glyph previous = null;
            for (Glyph glyph : line) {
                if (previous != null && glyph.left - (previous.left + previous.width) > Math.max(0.5f, glyph.space * 0.46f)
                        && value.charAt(value.length() - 1) != ' ') value.append(' ');
                value.append(glyph.text);
                previous = glyph;
            }
        }

        Map<String, List<Lesson>> toGroups() {
            Map<String, List<Lesson>> result = new TreeMap<>();
            for (GroupColumn column : bands) {
                List<Lesson> lessons = new ArrayList<>();
                for (Row row : column.rows) {
                    Lesson lesson = row.lesson();
                    if (lesson != null) lessons.add(lesson);
                }
                for (String group : groupNames(column.heading.text)) {
                    result.computeIfAbsent(group, ignored -> new ArrayList<>()).addAll(lessons);
                }
            }
            return result;
        }
    }

    private static java.util.Set<String> groupNames(String input) {
        String heading = input.toLowerCase(Locale.ROOT).replaceAll("\\s+", "")
                .replace('\\', '/').replace('|', '/');
        Matcher matches = GROUP.matcher(heading);
        java.util.Set<String> result = new LinkedHashSet<>();
        while (matches.find()) result.add(matches.group(1).replace('a', 'а') + "/" + matches.group(2));
        return result;
    }

    private static String timeRange(String input) {
        Matcher matcher = TIME.matcher(input);
        if (!matcher.find()) return input;
        String first = formattedTime(matcher);
        return matcher.find() ? first + "–" + formattedTime(matcher) : first;
    }

    private static String formattedTime(Matcher matcher) {
        String hour = matcher.group(1);
        return (hour.length() == 1 ? "0" + hour : hour) + ":" + matcher.group(2);
    }

    private static String clean(String input) {
        return input.replace('\u00a0', ' ').replaceAll("\\s+", " ").trim();
    }

    private File ocrDirectory() {
        return new File(context.getFilesDir(), "ocr-4.1.0/tessdata");
    }

    void clearTemporaryCache() throws IOException {
        synchronized (OCR_ASSETS_LOCK) {
            File directory = ocrDirectory();
            if (!directory.exists()) return;
            File[] files = directory.listFiles();
            if (files == null) throw new IOException("Не удалось прочитать временные файлы распознавания");
            for (File file : files) {
                if (file.isFile() && OCR_PENDING_FILE.matcher(file.getName()).matches()) {
                    Files.deleteIfExists(file.toPath());
                }
            }
        }
    }

    private File prepareOcr() throws IOException {
        synchronized (OCR_ASSETS_LOCK) {
            File directory = ocrDirectory();
            Files.createDirectories(directory.toPath());
            for (String language : new String[]{"rus", "eng"}) {
                String filename = language + ".traineddata";
                File target = new File(directory, filename);
                if (target.isFile()) continue;
                File pending = File.createTempFile(language, ".part", directory);
                try (InputStream source = context.getAssets().open("tessdata/" + filename)) {
                    Files.copy(source, pending.toPath(), StandardCopyOption.REPLACE_EXISTING);
                    Files.move(pending.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE,
                            StandardCopyOption.REPLACE_EXISTING);
                } finally {
                    Files.deleteIfExists(pending.toPath());
                }
            }
            return directory.getParentFile();
        }
    }

    private void recognize(Grid grid) throws IOException {
        File parent = prepareOcr();
        TessBaseAPI tess = new TessBaseAPI();
        try {
            if (!tess.init(parent.getAbsolutePath(), "rus")) throw new IOException("Could not load OCR data");
            for (int kind = Cell.TEXT; kind <= Cell.ROOM; kind++) {
                if (kind == Cell.GROUP && !tess.init(parent.getAbsolutePath(), "rus+eng")) {
                    throw new IOException("Could not load OCR data");
                }
                String allowed = switch (kind) {
                    case Cell.GROUP -> "0123456789/, абвгдеёжзийклмнопрстуфхцчшщъыьэюя";
                    case Cell.NUMBER -> "0123456789";
                    case Cell.TIME -> "0123456789.:-";
                    default -> "";
                };
                tess.setVariable("tessedit_char_whitelist", allowed);
                Map<Ink, List<Cell>> unique = new LinkedHashMap<>();
                for (Cell cell : grid.cells) {
                    if (cell.kind != kind) continue;
                    Ink ink = Ink.crop(grid.raster, cell);
                    if (ink != null) unique.computeIfAbsent(ink, ignored -> new ArrayList<>()).add(cell);
                }
                List<Ink> inks = new ArrayList<>(unique.keySet());
                if (kind == Cell.TEXT || kind == Cell.ROOM) {
                    for (int i = 0; i < inks.size(); i += 28) {
                        checkInterrupted();
                        ocrSheet(tess, inks.subList(i, Math.min(i + 28, inks.size())));
                    }
                    if (kind == Cell.TEXT) {
                        for (Ink ink : inks) {
                            checkInterrupted();
                            if (ink.confidence >= 82 || ink.height * ink.scale > 68) continue;
                            Reading reading = ocrSingle(tess, ink, TessBaseAPI.PageSegMode.PSM_SINGLE_LINE, 1);
                            if (reading.confidence >= Math.max(50, ink.confidence + 5)) ink.text = reading.text;
                        }
                    } else {
                        tess.setVariable("tessedit_char_whitelist", "0123456789/");
                        for (Ink ink : inks) {
                            checkInterrupted();
                            recognizeRoom(tess, ink);
                        }
                    }
                } else {
                    for (Ink ink : inks) {
                        checkInterrupted();
                        recognizeField(tess, ink, kind);
                    }
                }
                unique.forEach((ink, cells) -> cells.forEach(cell -> cell.text = ink.text));
            }
        } finally {
            tess.recycle();
        }
    }

    private static void recognizeRoom(TessBaseAPI tess, Ink ink) {
        String original = ink.text.replace(" ", "");
        if (ink.confidence >= 86 && NUMBERED_ROOM.matcher(original).matches()) {
            ink.text = original;
            return;
        }
        Reading green = ocrSingle(tess, ink, TessBaseAPI.PageSegMode.PSM_SINGLE_LINE, 0);
        Reading gray = ocrSingle(tess, ink, TessBaseAPI.PageSegMode.PSM_SINGLE_LINE, 1);
        if (NUMBERED_ROOM.matcher(green.text).matches() && green.text.equals(gray.text)
                && Math.min(green.confidence, gray.confidence) >= 55) {
            ink.text = green.text;
        }
    }

    private static void recognizeField(TessBaseAPI tess, Ink ink, int kind) {
        List<Reading> candidates = new ArrayList<>();
        if (kind == Cell.NUMBER) {
            candidates.add(ocrSingle(tess, ink, TessBaseAPI.PageSegMode.PSM_SINGLE_CHAR, 0));
            if (candidates.get(0).confidence < 85 || !NUMBER.matcher(candidates.get(0).text).matches()) {
                for (int channel = 0; channel < 3; channel++) {
                    candidates.add(ocrSingle(tess, ink, TessBaseAPI.PageSegMode.PSM_RAW_LINE, channel));
                    candidates.add(ocrSingle(tess, ink, TessBaseAPI.PageSegMode.PSM_SINGLE_CHAR, channel));
                }
            }
        } else {
            candidates.add(ocrSingle(tess, ink, TessBaseAPI.PageSegMode.PSM_SINGLE_LINE, 0));
            candidates.add(ocrSingle(tess, ink, TessBaseAPI.PageSegMode.PSM_SINGLE_LINE, 1));
            candidates.add(ocrSingle(tess, ink, TessBaseAPI.PageSegMode.PSM_RAW_LINE, 0));
        }

        int best = Integer.MIN_VALUE;
        for (Reading candidate : candidates) {
            String value = candidate.text;
            int score = candidate.confidence;
            if (kind == Cell.TIME) {
                Matcher match = OCR_TIME.matcher(value.replace(" ", ""));
                if (!match.matches()) continue;
                int start = Integer.parseInt(match.group(1)) * 60 + Integer.parseInt(match.group(2));
                int end = Integer.parseInt(match.group(3)) * 60 + Integer.parseInt(match.group(4));
                if (end <= start || end - start > 240) continue;
                value = twoDigits(match.group(1)) + ":" + match.group(2) + "–" + twoDigits(match.group(3)) + ":" + match.group(4);
            } else if (kind == Cell.GROUP) {
                java.util.Set<String> names = groupNames(value);
                if (names.isEmpty()) continue;
                score += names.size() * 35;
            } else if (!NUMBER.matcher(value).matches()) {
                continue;
            }
            if (score > best) {
                best = score;
                ink.text = value;
            }
        }
    }

    private static String twoDigits(String digits) {
        return digits.length() == 1 ? "0" + digits : digits;
    }

    private static final class Reading {
        final String text;
        final int confidence;

        Reading(String text, int confidence) {
            this.text = text;
            this.confidence = confidence;
        }
    }

    private static final class Ink {
        final int width, height;
        final int[] pixels, raw;
        final int scale;
        String text = "";
        int confidence;

        Ink(int width, int height, int[] pixels, int[] raw, int scale) {
            this.width = width;
            this.height = height;
            this.pixels = pixels;
            this.raw = raw;
            this.scale = scale;
        }

        static Ink crop(Raster raster, Cell cell) {
            int inset = Math.max(1, raster.width / 650);
            int x0 = Math.max(0, cell.left + inset), y0 = Math.max(0, cell.top + inset);
            int x1 = Math.min(raster.width, cell.right - inset + 1), y1 = Math.min(raster.height, cell.bottom - inset + 1);
            if (x1 <= x0 || y1 <= y0) return null;
            int background = 0;
            for (int y = y0; y < y1; y++) {
                for (int x = x0; x < x1; x++) background = Math.max(background, greenChannel(raster, x, y));
            }
            if (background < 80) return null;
            int left = x1, top = y1, right = x0 - 1, bottom = y0 - 1, count = 0;
            for (int y = y0; y < y1; y++) {
                for (int x = x0; x < x1; x++) {
                    if (greenChannel(raster, x, y) >= background - 45) continue;
                    left = Math.min(left, x);
                    top = Math.min(top, y);
                    right = Math.max(right, x);
                    bottom = Math.max(bottom, y);
                    count++;
                }
            }
            if (count < 4 || right < left || bottom - top < 2) return null;
            // The PNG was exported with subpixel antialiasing. Its green channel retains the
            // narrowest glyph strokes and also lets us remove the solid green or peach fill.
            left = Math.max(x0, left - 1);
            top = Math.max(y0, top - 1);
            right = Math.min(x1 - 1, right + 1);
            bottom = Math.min(y1 - 1, bottom + 1);
            if (cell.kind == Cell.TIME || cell.kind == Cell.NUMBER) {
                top = y0;
                bottom = y1 - 1;
            }
            int width = right - left + 1, height = bottom - top + 1;
            int[] pixels = new int[width * height];
            int[] raw = new int[pixels.length];
            for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
                int green = greenChannel(raster, left + x, top + y);
                int gray = Math.min(255, green * 255 / Math.max(1, background - 22));
                pixels[y * width + x] = grayPixel(gray);
                raw[y * width + x] = raster.pixels[(top + y) * raster.width + left + x];
            }
            return new Ink(width, height, pixels, raw, raster.width < 1650 ? 4 : raster.width < 2450 ? 3 : 2);
        }

        private static int greenChannel(Raster raster, int x, int y) {
            int color = raster.pixels[y * raster.width + x];
            return color >>> 24 < 128 ? 255 : (color >>> 8) & 255;
        }

        private static int grayPixel(int gray) {
            return 0xff000000 | (gray << 16) | (gray << 8) | gray;
        }

        Bitmap bitmap(int variant) {
            int[] source = pixels;
            int upsample = scale;
            if (variant > 0) {
                source = new int[raw.length];
                for (int i = 0; i < raw.length; i++) {
                    int color = raw[i];
                    int r = (color >>> 16) & 255;
                    int g = (color >>> 8) & 255;
                    int b = color & 255;
                    int gray = variant == 1 ? (77 * r + 150 * g + 29 * b) >>> 8 : b;
                    source[i] = grayPixel(gray);
                }
                upsample += 2;
            }
            Bitmap original = Bitmap.createBitmap(source, width, height, Bitmap.Config.ARGB_8888);
            Bitmap enlarged = Bitmap.createScaledBitmap(original, width * upsample, height * upsample, true);
            original.recycle();
            return enlarged;
        }

        @Override public int hashCode() {
            return 31 * (31 * width + height) + Arrays.hashCode(pixels);
        }

        @Override public boolean equals(Object other) {
            if (!(other instanceof Ink)) return false;
            Ink ink = (Ink) other;
            return width == ink.width && height == ink.height && Arrays.equals(pixels, ink.pixels);
        }
    }

    private static Reading ocrSingle(TessBaseAPI tess, Ink ink, int mode, int variant) {
        Bitmap text = ink.bitmap(variant);
        Bitmap field = Bitmap.createBitmap(text.getWidth() + 40, text.getHeight() + 40, Bitmap.Config.ARGB_8888);
        try {
            field.eraseColor(Color.WHITE);
            new android.graphics.Canvas(field).drawBitmap(text, 20, 20, null);
            tess.setPageSegMode(mode);
            tess.setImage(field);
            String recognized = tess.getUTF8Text();
            Reading reading = new Reading(recognized == null ? "" : clean(recognized), tess.meanConfidence());
            tess.clear();
            return reading;
        } finally {
            field.recycle();
            text.recycle();
        }
    }

    private static void ocrSheet(TessBaseAPI tess, List<Ink> inks) {
        int width = 60;
        int height = 20;
        int[] limits = new int[inks.size()];
        for (int i = 0; i < inks.size(); i++) {
            Ink ink = inks.get(i);
            width = Math.max(width, ink.width * ink.scale + 40);
            height += ink.height * ink.scale + 24;
            limits[i] = height - 12;
        }
        Bitmap sheet = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        try {
            sheet.eraseColor(Color.WHITE);
            android.graphics.Canvas canvas = new android.graphics.Canvas(sheet);
            int y = 20;
            for (Ink ink : inks) {
                Bitmap text = ink.bitmap(0);
                canvas.drawBitmap(text, 20, y, null);
                y += text.getHeight() + 24;
                text.recycle();
            }
            tess.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_COLUMN);
            tess.setImage(sheet);
            tess.getUTF8Text();
            ResultIterator iterator = tess.getResultIterator();
            if (iterator == null) return;
            try {
                int level = TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE;
                iterator.begin();
                do {
                    int[] box = iterator.getBoundingBox(level);
                    String line = iterator.getUTF8Text(level);
                    if (box == null || line == null || line.trim().isEmpty()) continue;
                    int center = (box[1] + box[3]) / 2;
                    int index = 0;
                    while (index < limits.length && center > limits[index]) index++;
                    if (index >= inks.size()) continue;
                    Ink ink = inks.get(index);
                    int confidence = Math.round(iterator.confidence(level));
                    ink.confidence = ink.text.isEmpty() ? confidence : Math.min(ink.confidence, confidence);
                    ink.text = clean(ink.text + " " + line);
                } while (iterator.next(level));
            } finally {
                iterator.delete();
                tess.clear();
            }
        } finally {
            sheet.recycle();
        }
    }
}
