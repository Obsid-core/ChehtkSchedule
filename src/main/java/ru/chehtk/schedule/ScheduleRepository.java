package ru.chehtk.schedule;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Network;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ScheduleRepository {
    public static final String SITE = "https://chehtk.gosuslugi.ru/";
    public static final String SCHEDULE_PAGE = SITE + "grafik-zanyatiy/";

    private static final String LAST_CHECKED = "last_checked";
    private static final String PREFER_PNG = "prefer_png_";
    private static final String DELETED_DOCUMENT = "deleted_document_";
    private static final String DOCUMENT_PAGE_PREFIX = "/svedeniya-ob-obrazovatelnoy-organizatsii/dokumenty/";
    private static final int PAGE_LIMIT = 4 * 1024 * 1024;
    private static final int DOCUMENT_LIMIT = 24 * 1024 * 1024;
    private static final Pattern MEDIA_TAG = Pattern.compile(
            "<(a|img|source|object|embed|iframe)(?=[\\s/>])",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ATTRIBUTE = Pattern.compile(
            "([\\w:-]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s<>]+))");
    private static final Pattern DATE = Pattern.compile(
            "(?<!\\d)(\\d{1,2})[.\\-_](\\d{1,2})[.\\-_](20\\d{2})(?!\\d)"
                    + "|(?<!\\d)(20\\d{2})[.\\-_](\\d{1,2})[.\\-_](\\d{1,2})(?!\\d)");
    private static final Pattern SCHEDULE_TITLE = Pattern.compile(
            "расписани[еияю]|график\\s+занятий|raspisani|grafik-zanyatiy", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern HTML_ENTITY = Pattern.compile("&#(?:[xX]([0-9a-fA-F]+)|([0-9]+));");
    private static final Pattern CACHE_FILENAME = Pattern.compile("(\\d{4}-\\d{2}-\\d{2})\\.(pdf|png)");
    private static final String DOWNLOAD_PREFIX = "download-";
    private static final String DOWNLOAD_SUFFIX = ".tmp";
    private static final Pattern PUBLISHED_IMAGE = Pattern.compile(
            "/netcat_files/userfiles/\\d{1,2}\\.\\d{1,2}\\.20\\d{2}\\.png");
    private static final byte[] PDF_HEADER = "%PDF-".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] PNG_HEADER = {(byte) 137, 80, 78, 71, 13, 10, 26, 10};
    private static final byte[] PNG_END = {0, 0, 0, 0, 73, 69, 78, 68, (byte) 174, 66, 96, (byte) 130};
    private static final ReentrantLock ARCHIVE_OPERATIONS = new ReentrantLock(true);
    private static final Object STORAGE = new Object();

    private final File cache;
    private final SharedPreferences preferences;
    private final DocumentSource source;

    public ScheduleRepository(Context context) {
        this(new File(context.getFilesDir(), "college-schedules"),
                context.getSharedPreferences("schedule_repository", Context.MODE_PRIVATE),
                (address, limit, allowed) -> fetch(address, limit, allowed, null));
    }

    ScheduleRepository(File cache, SharedPreferences preferences, DocumentSource source) {
        this.cache = cache;
        this.preferences = preferences;
        this.source = source;
    }

    @FunctionalInterface
    interface DocumentSource {
        byte[] fetch(URI address, int limit, BooleanSupplier allowed) throws IOException;
    }

    public static final class Day {
        public final LocalDate date;
        public final File pdf;
        public final File png;
        public final String pdfRevision;
        public final String pngRevision;
        public final boolean preferPng;

        private Day(LocalDate date, File pdf, File png, String pdfRevision, String pngRevision, boolean preferPng) {
            this.date = date;
            this.pdf = pdf;
            this.png = png;
            this.pdfRevision = pdfRevision;
            this.pngRevision = pngRevision;
            this.preferPng = preferPng;
        }
    }

    public static final class Update {
        public final List<Day> days;
        public final boolean complete;
        public final Set<LocalDate> changedDates;
        public final String problem;

        private Update(List<Day> days, Set<LocalDate> changedDates, IOException failure) {
            this.days = Collections.unmodifiableList(days);
            this.changedDates = Collections.unmodifiableSet(changedDates);
            this.complete = failure == null;
            this.problem = failure == null ? null : failure.getLocalizedMessage();
        }
    }

    private enum SaveResult { UNCHANGED, UPDATED, DELETED }

    public long lastChecked() {
        return preferences.getLong(LAST_CHECKED, 0);
    }

    public List<Day> load() throws IOException {
        synchronized (STORAGE) {
            return loadArchive();
        }
    }

    private List<Day> loadArchive() throws IOException {
        Map<LocalDate, Day> days = new HashMap<>();
        for (File file : archiveFiles()) {
            Matcher match = CACHE_FILENAME.matcher(file.getName());
            if (!match.matches()) continue;
            LocalDate date = cacheDate(match);
            if (date == null) continue;
            BasicFileAttributes attributes;
            try {
                attributes = Files.readAttributes(file.toPath(), BasicFileAttributes.class);
            } catch (NoSuchFileException removed) {
                continue;
            }
            if (!attributes.isRegularFile() || attributes.size() == 0) continue;
            String revision = attributes.lastModifiedTime() + ":" + attributes.size() + ":" + attributes.fileKey();
            Day previous = days.get(date);
            File pdf = previous == null ? null : previous.pdf;
            File png = previous == null ? null : previous.png;
            String pdfRevision = previous == null ? "-" : previous.pdfRevision;
            String pngRevision = previous == null ? "-" : previous.pngRevision;
            if ("pdf".equals(match.group(2))) {
                pdf = file;
                pdfRevision = revision;
            } else {
                png = file;
                pngRevision = revision;
            }
            days.put(date, new Day(date, pdf, png, pdfRevision, pngRevision,
                    preferences.getBoolean(PREFER_PNG + date, false)));
        }
        List<Day> sorted = new ArrayList<>(days.values());
        sorted.sort(Comparator.comparing((Day day) -> day.date).reversed());
        return sorted;
    }

    public long archiveSize() throws IOException {
        synchronized (STORAGE) {
            long total = 0;
            for (File file : archiveFiles()) {
                if (isArchiveDocument(file)) total += file.length();
            }
            return total;
        }
    }

    public void deleteDocument(LocalDate date, String format) throws IOException {
        if (!"pdf".equals(format) && !"png".equals(format)) {
            throw new IllegalArgumentException("Неподдерживаемый формат: " + format);
        }
        File file = new File(cache, date + "." + format);
        lockOperations();
        try {
            synchronized (STORAGE) {
                deleteArchiveDocument(file);
            }
        } finally {
            ARCHIVE_OPERATIONS.unlock();
        }
    }

    public void clearArchive() throws IOException {
        clearFiles(false);
    }

    public void clearTemporaryCache() throws IOException {
        clearFiles(true);
    }

    private void clearFiles(boolean temporary) throws IOException {
        lockOperations();
        try {
            synchronized (STORAGE) {
                IOException failure = null;
                for (File file : archiveFiles()) {
                    try {
                        if (temporary) {
                            if (isTemporaryDownload(file)) Files.deleteIfExists(file.toPath());
                        } else if (isArchiveDocument(file)) {
                            deleteArchiveDocument(file);
                        }
                    } catch (IOException error) {
                        if (failure == null) failure = error;
                        else failure.addSuppressed(error);
                    }
                }
                if (failure != null) throw failure;
            }
        } finally {
            ARCHIVE_OPERATIONS.unlock();
        }
    }

    private File[] archiveFiles() throws IOException {
        if (!cache.exists()) return new File[0];
        File[] files = cache.listFiles();
        if (files == null) throw new IOException("Не удалось открыть сохранённые расписания");
        return files;
    }

    private static LocalDate cacheDate(Matcher match) {
        try {
            return LocalDate.parse(match.group(1));
        } catch (DateTimeException malformed) {
            return null;
        }
    }

    private static boolean isArchiveDocument(File file) {
        Matcher match = CACHE_FILENAME.matcher(file.getName());
        return file.isFile() && match.matches() && cacheDate(match) != null;
    }

    private static boolean isTemporaryDownload(File file) {
        String name = file.getName();
        return file.isFile() && name.startsWith(DOWNLOAD_PREFIX) && name.endsWith(DOWNLOAD_SUFFIX);
    }

    private void deleteArchiveDocument(File file) throws IOException {
        if (!isArchiveDocument(file)) return;
        String filename = file.getName();
        String deletedKey = DELETED_DOCUMENT + filename;
        String fingerprint = fingerprint(digest(file));
        if (!preferences.edit().putString(deletedKey, fingerprint).commit()) {
            throw new IOException("Не удалось записать удаление файла " + filename);
        }
        try {
            Files.deleteIfExists(file.toPath());
        } catch (IOException failure) {
            preferences.edit().remove(deletedKey).apply();
            throw new IOException("Не удалось удалить файл " + filename, failure);
        }
        preferences.edit().remove(PREFER_PNG + filename.substring(0, filename.length() - 4)).apply();
    }

    public Update refresh() throws IOException {
        return refresh(message -> {}, () -> true);
    }

    public Update refresh(Consumer<String> progress) throws IOException {
        return refresh(progress, () -> true);
    }

    public Update refresh(BooleanSupplier allowed) throws IOException {
        return refresh(message -> {}, allowed);
    }

    public Update refresh(Consumer<String> progress, BooleanSupplier allowed) throws IOException {
        return refresh(progress, allowed, null);
    }

    public Update refresh(BooleanSupplier allowed, Network network) throws IOException {
        return refresh(message -> {}, allowed, network);
    }

    public Update refresh(Consumer<String> progress, BooleanSupplier allowed, Network network) throws IOException {
        return refresh(progress, days -> {}, allowed, network, false);
    }

    Update refresh(Consumer<String> progress, Consumer<List<Day>> archiveChanged, BooleanSupplier allowed,
                   Network network, boolean restoreDeleted) throws IOException {
        DocumentSource activeSource = network == null ? source
                : (address, limit, guard) -> fetch(address, limit, guard, network);
        lockOperations();
        try {
            return refreshLocked(progress, archiveChanged, allowed, activeSource, restoreDeleted);
        } finally {
            ARCHIVE_OPERATIONS.unlock();
        }
    }

    private static void lockOperations() throws InterruptedIOException {
        try {
            ARCHIVE_OPERATIONS.lockInterruptibly();
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Операция прервана");
        }
    }

    private static void checkAllowed(BooleanSupplier allowed) throws IOException {
        checkInterrupted();
        if (!allowed.getAsBoolean()) {
            throw new InterruptedIOException("Проверка остановлена из-за настроек или состояния сети");
        }
    }

    private static void checkInterrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Операция прервана");
    }

    private Update refreshLocked(Consumer<String> progress, Consumer<List<Day>> archiveChanged,
                                 BooleanSupplier allowed, DocumentSource activeSource, boolean restoreDeleted)
            throws IOException {
        Map<String, Set<URI>> assets = new LinkedHashMap<>();
        Map<URI, LocalDate> documentPages = new LinkedHashMap<>();
        IOException error = null;
        boolean firstCheck = lastChecked() == 0 && load().isEmpty();
        for (String page : new String[]{SCHEDULE_PAGE, SITE}) {
            checkAllowed(allowed);
            progress.accept(SCHEDULE_PAGE.equals(page) ? "Проверка раздела расписания" : "Проверка главной страницы колледжа");
            URI address = URI.create(page);
            try {
                String html = new String(activeSource.fetch(address, PAGE_LIMIT, allowed), StandardCharsets.UTF_8);
                collectAssets(address, html, assets, documentPages, null);
            } catch (IOException failure) {
                checkAllowed(allowed);
                error = failure;
            }
        }
        // The college schedule page links to document details that hold the actual PDF.
        for (Map.Entry<URI, LocalDate> detail : documentPages.entrySet()) {
            checkAllowed(allowed);
            progress.accept("Открываем публикацию расписания за " + detail.getValue());
            try {
                String html = new String(activeSource.fetch(detail.getKey(), PAGE_LIMIT, allowed), StandardCharsets.UTF_8);
                collectAssets(detail.getKey(), html, assets, null, detail.getValue());
            } catch (IOException failure) {
                checkAllowed(allowed);
                error = failure;
            }
        }
        if (assets.isEmpty()) {
            if (error != null) throw error;
            throw new IOException("На сайте не найдены файлы расписания с датами");
        }
        boolean allPagesRead = error == null;
        Map<String, SaveResult> saved = new LinkedHashMap<>();
        Set<LocalDate> changedDates = new LinkedHashSet<>();
        int nextFile = 0;
        List<String> filenames = new ArrayList<>(assets.keySet());
        // Prefer PDFs so a date can be shown quickly without waiting for image recognition.
        filenames.sort(Comparator.comparing(filename -> !filename.endsWith(".pdf")));
        for (String filename : filenames) {
            checkAllowed(allowed);
            progress.accept("Проверка документов " + ++nextFile + " из " + assets.size() + " · " + filename);
            try {
                SaveResult result = save(filename, assets.get(filename), allowed, activeSource, restoreDeleted);
                saved.put(filename, result);
                if (result == SaveResult.UPDATED) {
                    if (!firstCheck) changedDates.add(LocalDate.parse(filename.substring(0, filename.length() - 4)));
                    List<Day> available;
                    synchronized (STORAGE) {
                        SharedPreferences.Editor updates = preferences.edit();
                        updatePreferredSources(assets, saved, false, updates);
                        updates.apply();
                        available = loadArchive();
                    }
                    archiveChanged.accept(available);
                }
            } catch (IOException failure) {
                checkAllowed(allowed);
                error = failure;
            }
        }
        if (saved.isEmpty()) throw error == null ? new IOException("Файлы недоступны") : error;
        checkAllowed(allowed);
        progress.accept("Обновление локального архива");
        synchronized (STORAGE) {
            SharedPreferences.Editor updates = preferences.edit();
            updatePreferredSources(assets, saved, allPagesRead, updates);
            updates.putLong(LAST_CHECKED, System.currentTimeMillis()).apply();
            return new Update(loadArchive(), changedDates, error);
        }
    }

    private static void updatePreferredSources(Map<String, Set<URI>> assets,
                                               Map<String, SaveResult> saved, boolean allPagesRead,
                                               SharedPreferences.Editor updates) {
        Set<String> dates = new LinkedHashSet<>();
        for (Map.Entry<String, SaveResult> document : saved.entrySet()) {
            String filename = document.getKey();
            if (document.getValue() != SaveResult.DELETED) dates.add(filename.substring(0, filename.length() - 4));
        }
        for (String date : dates) {
            String pdf = date + ".pdf";
            String png = date + ".png";
            // A successful changed file is stronger evidence than a cached copy of the other format.
            if (saved.get(pdf) == SaveResult.UPDATED) {
                updates.remove(PREFER_PNG + date);
            } else if (saved.get(png) == SaveResult.UPDATED) {
                updates.putBoolean(PREFER_PNG + date, true);
            } else if (allPagesRead && saved.get(png) == SaveResult.UNCHANGED && !assets.containsKey(pdf)) {
                updates.putBoolean(PREFER_PNG + date, true);
            } else if (allPagesRead && saved.get(pdf) == SaveResult.UNCHANGED && !assets.containsKey(png)) {
                updates.remove(PREFER_PNG + date);
            }
        }
    }

    private SaveResult save(String filename, Set<URI> addresses, BooleanSupplier allowed, DocumentSource activeSource,
                            boolean restoreDeleted) throws IOException {
        IOException failure = null;
        for (URI address : addresses) {
            checkAllowed(allowed);
            try {
                byte[] contents = activeSource.fetch(address, DOCUMENT_LIMIT, allowed);
                if (!validDocument(filename, contents)) {
                    throw new IOException("Сайт вернул неполный или неверный файл " + filename);
                }
                checkAllowed(allowed);
                synchronized (STORAGE) {
                    return publish(filename, contents, allowed, restoreDeleted);
                }
            } catch (IOException error) {
                failure = error;
            }
        }
        throw failure == null ? new IOException("Ссылка на расписание отсутствует") : failure;
    }

    private SaveResult publish(String filename, byte[] contents, BooleanSupplier allowed, boolean restoreDeleted)
            throws IOException {
        File destination = new File(cache, filename);
        String deletedKey = DELETED_DOCUMENT + filename;
        String deleted = preferences.getString(deletedKey, null);
        byte[] sourceDigest = sha256().digest(contents);
        if (!restoreDeleted && !destination.exists() && deleted != null && deleted.equals(fingerprint(sourceDigest))) {
            return SaveResult.DELETED;
        }
        if (destination.length() == contents.length && MessageDigest.isEqual(digest(destination), sourceDigest)) {
            if (deleted != null) preferences.edit().remove(deletedKey).apply();
            return SaveResult.UNCHANGED;
        }
        Files.createDirectories(cache.toPath());
        File temporary = File.createTempFile(DOWNLOAD_PREFIX, DOWNLOAD_SUFFIX, cache);
        try {
            Files.write(temporary.toPath(), contents);
            checkAllowed(allowed);
            Files.move(temporary.toPath(), destination.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary.toPath());
        }
        if (deleted != null) preferences.edit().remove(deletedKey).apply();
        return SaveResult.UPDATED;
    }

    private static byte[] digest(File file) throws IOException {
        MessageDigest digest = sha256();
        try (InputStream input = Files.newInputStream(file.toPath())) {
            byte[] buffer = new byte[8192];
            for (int count; (count = input.read(buffer)) != -1; ) digest.update(buffer, 0, count);
        }
        return digest.digest();
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private static String fingerprint(byte[] digest) {
        return Base64.getEncoder().encodeToString(digest);
    }

    private static boolean validDocument(String filename, byte[] contents) {
        if (filename.endsWith(".pdf")) {
            return matchesAt(contents, PDF_HEADER, 0)
                    && new String(contents, Math.max(0, contents.length - 1024),
                    Math.min(contents.length, 1024), StandardCharsets.US_ASCII).contains("%%EOF");
        }
        return matchesAt(contents, PNG_HEADER, 0)
                && matchesAt(contents, PNG_END, contents.length - PNG_END.length);
    }

    private static boolean matchesAt(byte[] contents, byte[] signature, int offset) {
        if (offset < 0 || offset + signature.length > contents.length) return false;
        for (int index = 0; index < signature.length; index++) {
            if (contents[offset + index] != signature[index]) return false;
        }
        return true;
    }

    static Map<String, Set<URI>> findAssets(URI page, String html) {
        Map<String, Set<URI>> files = new LinkedHashMap<>();
        collectAssets(page, html, files, null, null);
        return files;
    }

    private static void collectAssets(URI page, String html, Map<String, Set<URI>> files,
                                      Map<URI, LocalDate> details, LocalDate publicationDate) {
        html = withoutComments(html);
        Matcher tags = MEDIA_TAG.matcher(html);
        int next = 0;
        while (tags.find(next)) {
            int end = tagEnd(html, tags.end());
            next = end < 0 ? tags.end() : end + 1;
            if (end < 0) continue;
            String tag = tags.group(1).toLowerCase(Locale.ROOT);
            Map<String, String> attributes = attributes(html.substring(tags.end(), end));
            Set<String> links = new LinkedHashSet<>();
            for (String key : new String[]{"href", "src", "data-src", "data-original", "data"}) {
                String url = attributes.get(key);
                if (url != null) links.add(url);
            }
            for (String key : new String[]{"srcset", "data-srcset"}) {
                String srcset = attributes.get(key);
                if (srcset == null) continue;
                for (String source : srcset.split(",")) {
                    links.add(source.trim().split("\\s+", 2)[0]);
                }
            }
            String labels = String.join(" ", attributes.getOrDefault("title", ""),
                    attributes.getOrDefault("alt", ""), attributes.getOrDefault("aria-label", ""));
            if ("a".equals(tag)) {
                int close = html.indexOf("</a", next);
                if (close >= 0 && close - next < 450) {
                    labels += " " + visibleText(html.substring(next, close));
                }
            }
            for (String link : links) {
                URI url = resolve(page, link);
                if (url == null || url.getPath() == null) continue;
                String path = url.getPath().toLowerCase(Locale.ROOT);
                if (!path.endsWith(".pdf") && !path.endsWith(".png")) {
                    if (details != null && "a".equals(tag) && path.startsWith(DOCUMENT_PAGE_PREFIX)
                            && path.endsWith(".html") && "chehtk.gosuslugi.ru".equalsIgnoreCase(url.getHost())
                            && SCHEDULE_TITLE.matcher(path + " " + labels).find()) {
                        LocalDate date = dateIn(labels);
                        if (date == null) date = dateIn(path);
                        details.putIfAbsent(url, date);
                    }
                    continue;
                }
                LocalDate date = dateIn(path.substring(path.lastIndexOf('/') + 1));
                if (date == null) date = dateIn(labels);
                boolean scheduleFile = PUBLISHED_IMAGE.matcher(path).matches()
                        || SCHEDULE_TITLE.matcher(path + " " + labels).find();
                boolean inSchedule = (SCHEDULE_PAGE.equals(page.toString())
                        || page.getPath().startsWith(DOCUMENT_PAGE_PREFIX)) && path.startsWith("/netcat_files/");
                if ((!inSchedule && !scheduleFile) || date == null) {
                    LocalDate nearby = nearbyDate(html, tags.start());
                    if (nearby != null) {
                        // Context qualifies an image and supplies a date only when its own metadata omits one.
                        scheduleFile = true;
                        if (date == null) date = nearby;
                    }
                }
                if (date == null) date = dateIn(path);
                if (date == null && inSchedule) date = publicationDate;
                if (date == null || (!inSchedule && !scheduleFile)) continue;
                String filename = date + path.substring(path.length() - 4);
                files.computeIfAbsent(filename, unused -> new LinkedHashSet<>()).add(url);
            }
        }
    }

    private static String withoutComments(String html) {
        int start = html.indexOf("<!--");
        if (start < 0) return html;
        StringBuilder visible = new StringBuilder(html.length());
        int from = 0;
        while (start >= 0) {
            visible.append(html, from, start).append(' ');
            int end = html.indexOf("-->", start + 4);
            if (end < 0) return visible.toString();
            from = end + 3;
            start = html.indexOf("<!--", from);
        }
        return visible.append(html, from, html.length()).toString();
    }

    private static int tagEnd(String html, int start) {
        char quote = 0;
        for (int i = start; i < html.length(); i++) {
            char current = html.charAt(i);
            if (quote != 0) {
                if (current == quote) quote = 0;
            } else if (current == '\'' || current == '"') {
                quote = current;
            } else if (current == '>') {
                return i;
            } else if (current == '<') {
                return -1;
            }
        }
        return -1;
    }

    private static Map<String, String> attributes(String tag) {
        Map<String, String> attributes = new HashMap<>();
        Matcher matcher = ATTRIBUTE.matcher(tag);
        while (matcher.find()) {
            String value = matcher.group(2);
            if (value == null) value = matcher.group(3);
            if (value == null) value = matcher.group(4);
            String name = matcher.group(1).toLowerCase(Locale.ROOT);
            attributes.putIfAbsent(name, decode(value));
        }
        return attributes;
    }

    private static String decode(String value) {
        Matcher entities = HTML_ENTITY.matcher(value);
        StringBuffer decoded = new StringBuffer();
        while (entities.find()) {
            String replacement = entities.group();
            try {
                int codePoint = entities.group(1) == null
                        ? Integer.parseInt(entities.group(2))
                        : Integer.parseInt(entities.group(1), 16);
                if (Character.isValidCodePoint(codePoint)) replacement = new String(Character.toChars(codePoint));
            } catch (NumberFormatException ignored) {
                // Preserve malformed entities as ordinary text.
            }
            entities.appendReplacement(decoded, Matcher.quoteReplacement(replacement));
        }
        entities.appendTail(decoded);
        return decoded.toString().replace("&quot;", "\"").replace("&apos;", "'")
                .replace("&nbsp;", " ").replace("&amp;", "&");
    }

    private static String visibleText(String html) {
        return decode(html.replaceAll("<[^>]+>", " ")).replaceAll("\\s+", " ").trim();
    }

    private static LocalDate nearbyDate(String html, int start) {
        String text = visibleText(html.substring(Math.max(0, start - 650), start));
        Matcher titles = SCHEDULE_TITLE.matcher(text);
        int afterTitle = -1;
        while (titles.find()) afterTitle = titles.end();
        if (afterTitle < 0 || text.length() - afterTitle > 110) return null;
        return dateIn(text.substring(afterTitle));
    }

    private static LocalDate dateIn(String text) {
        Matcher dates = DATE.matcher(text);
        while (dates.find()) {
            try {
                if (dates.group(1) != null) {
                    return LocalDate.of(Integer.parseInt(dates.group(3)),
                            Integer.parseInt(dates.group(2)), Integer.parseInt(dates.group(1)));
                }
                return LocalDate.of(Integer.parseInt(dates.group(4)),
                        Integer.parseInt(dates.group(5)), Integer.parseInt(dates.group(6)));
            } catch (DateTimeException ignored) {
                // A path or label may contain several number strings before the date.
            }
        }
        return null;
    }

    private static URI resolve(URI base, String link) {
        try {
            URI address = base.resolve(new URI(link.trim().replace(" ", "%20")));
            if (!"https".equalsIgnoreCase(address.getScheme()) || address.getUserInfo() != null
                    || (address.getPort() != -1 && address.getPort() != 443)) return null;
            String host = address.getHost();
            if (!"chehtk.gosuslugi.ru".equalsIgnoreCase(host)
                    && !"media.gosweb.gosuslugi.ru".equalsIgnoreCase(host)) return null;
            if (address.getRawFragment() == null) return address;
            return URI.create(address.toString().split("#", 2)[0]);
        } catch (IllegalArgumentException | java.net.URISyntaxException invalid) {
            return null;
        }
    }

    private static byte[] fetch(URI address, int limit, BooleanSupplier allowed, Network network) throws IOException {
        try {
            return read(address, limit, allowed, network);
        } catch (java.net.SocketTimeoutException timeout) {
            return read(address, limit, allowed, network);
        }
    }

    private static byte[] read(URI address, int limit, BooleanSupplier allowed, Network network) throws IOException {
        for (int redirect = 0; redirect <= 3; redirect++) {
            checkAllowed(allowed);
            URL url = address.toURL();
            HttpURLConnection connection = (HttpURLConnection) (network == null
                    ? url.openConnection() : network.openConnection(url));
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(7000);
            connection.setUseCaches(false);
            connection.setRequestProperty("User-Agent", "CollegeSchedule/1.0 (Android)");
            connection.setRequestProperty("Cache-Control", "no-cache");
            try {
                int status = connection.getResponseCode();
                if (status >= 300 && status < 400) {
                    String location = connection.getHeaderField("Location");
                    if (location == null || (address = resolve(address, location)) == null) {
                        throw new IOException("Сайт перенаправил запрос на другой адрес");
                    }
                    continue;
                }
                if (status != 200) throw new IOException("Сайт ответил HTTP " + status);
                if (connection.getContentLengthLong() > limit) {
                    throw new IOException("Файл слишком большой");
                }
                try (InputStream input = connection.getInputStream();
                     ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                    byte[] buffer = new byte[8192];
                    int nextPolicyCheck = 0;
                    for (int count; (count = input.read(buffer)) != -1; ) {
                        checkInterrupted();
                        if (output.size() >= nextPolicyCheck) {
                            checkAllowed(allowed);
                            nextPolicyCheck = output.size() + 256 * 1024;
                        }
                        if (output.size() + count > limit) throw new IOException("Файл слишком большой");
                        output.write(buffer, 0, count);
                    }
                    return output.toByteArray();
                }
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException("Слишком много перенаправлений сайта");
    }
}
