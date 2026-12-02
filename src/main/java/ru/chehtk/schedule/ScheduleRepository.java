package ru.chehtk.schedule;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ScheduleRepository {
    public static final String SITE = "https://chehtk.gosuslugi.ru/";
    public static final String SCHEDULE_PAGE = SITE + "grafik-zanyatiy/";

    private static final String LAST_CHECKED = "last_checked";
    private static final String PREFER_PNG = "prefer_png_";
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
    private static final Pattern PUBLISHED_IMAGE = Pattern.compile(
            "/netcat_files/userfiles/\\d{1,2}\\.\\d{1,2}\\.20\\d{2}\\.png");
    private static final byte[] PDF_HEADER = "%PDF-".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] PNG_HEADER = {(byte) 137, 80, 78, 71, 13, 10, 26, 10};
    private static final byte[] PNG_END = {0, 0, 0, 0, 73, 69, 78, 68, (byte) 174, 66, 96, (byte) 130};

    private final File cache;
    private final SharedPreferences preferences;

    public ScheduleRepository(Context context) {
        cache = new File(context.getFilesDir(), "college-schedules");
        preferences = context.getSharedPreferences("schedule_repository", Context.MODE_PRIVATE);
    }

    public static final class Day {
        public final LocalDate date;
        public final File pdf;
        public final File png;
        public final boolean preferPng;

        private Day(LocalDate date, File pdf, File png, boolean preferPng) {
            this.date = date;
            this.pdf = pdf;
            this.png = png;
            this.preferPng = preferPng;
        }
    }

    public static final class Update {
        public final List<Day> days;
        public final boolean complete;

        private Update(List<Day> days, boolean complete) {
            this.days = days;
            this.complete = complete;
        }
    }

    public long lastChecked() {
        return preferences.getLong(LAST_CHECKED, 0);
    }

    public List<Day> load() throws IOException {
        if (!cache.exists()) return new ArrayList<>();
        File[] files = cache.listFiles();
        if (files == null) throw new IOException("Не удалось открыть сохранённые расписания");
        Map<LocalDate, Day> days = new HashMap<>();
        for (File file : files) {
            Matcher match = CACHE_FILENAME.matcher(file.getName());
            if (!file.isFile() || !match.matches() || file.length() == 0) continue;
            LocalDate date = LocalDate.parse(match.group(1));
            Day previous = days.get(date);
            File pdf = previous == null ? null : previous.pdf;
            File png = previous == null ? null : previous.png;
            if ("pdf".equals(match.group(2))) pdf = file;
            else png = file;
            days.put(date, new Day(date, pdf, png, preferences.getBoolean(PREFER_PNG + date, false)));
        }
        List<Day> sorted = new ArrayList<>(days.values());
        sorted.sort(Comparator.comparing((Day day) -> day.date).reversed());
        return sorted;
    }

    public synchronized Update refresh() throws IOException {
        Map<String, Set<URI>> assets = new LinkedHashMap<>();
        IOException error = null;
        for (String page : new String[]{SCHEDULE_PAGE, SITE}) {
            URI address = URI.create(page);
            try {
                String html = new String(fetch(address, PAGE_LIMIT), StandardCharsets.UTF_8);
                for (Map.Entry<String, Set<URI>> item : findAssets(address, html).entrySet()) {
                    assets.computeIfAbsent(item.getKey(), unused -> new LinkedHashSet<>()).addAll(item.getValue());
                }
            } catch (IOException failure) {
                error = failure;
            }
        }
        if (assets.isEmpty()) {
            if (error != null) throw error;
            throw new IOException("На сайте не найдены файлы расписания с датами");
        }
        if (!cache.isDirectory() && !cache.mkdirs()) {
            throw new IOException("Не удалось создать папку для расписаний");
        }
        boolean allPagesRead = error == null;
        Map<String, Boolean> saved = new LinkedHashMap<>();
        for (Map.Entry<String, Set<URI>> item : assets.entrySet()) {
            try {
                saved.put(item.getKey(), save(item.getKey(), item.getValue()));
            } catch (IOException failure) {
                error = failure;
            }
        }
        if (saved.isEmpty()) throw error == null ? new IOException("Файлы недоступны") : error;
        SharedPreferences.Editor updates = preferences.edit();
        updatePreferredSources(assets, saved, allPagesRead, updates);
        updates.putLong(LAST_CHECKED, System.currentTimeMillis()).apply();
        return new Update(load(), error == null);
    }

    private static void updatePreferredSources(Map<String, Set<URI>> assets,
                                               Map<String, Boolean> saved, boolean allPagesRead,
                                               SharedPreferences.Editor updates) {
        Set<String> dates = new LinkedHashSet<>();
        for (String filename : saved.keySet()) dates.add(filename.substring(0, filename.length() - 4));
        for (String date : dates) {
            String pdf = date + ".pdf";
            String png = date + ".png";
            // A successful changed file is stronger evidence than a cached copy of the other format.
            if (Boolean.TRUE.equals(saved.get(pdf))) {
                updates.remove(PREFER_PNG + date);
            } else if (Boolean.TRUE.equals(saved.get(png))) {
                updates.putBoolean(PREFER_PNG + date, true);
            } else if (allPagesRead && saved.containsKey(png) && !assets.containsKey(pdf)) {
                updates.putBoolean(PREFER_PNG + date, true);
            } else if (allPagesRead && saved.containsKey(pdf) && !assets.containsKey(png)) {
                updates.remove(PREFER_PNG + date);
            }
        }
    }

    private boolean save(String filename, Set<URI> addresses) throws IOException {
        IOException failure = null;
        for (URI address : addresses) {
            try {
                byte[] contents = fetch(address, DOCUMENT_LIMIT);
                if (!validDocument(filename, contents)) {
                    throw new IOException("Сайт вернул неполный или неверный файл " + filename);
                }
                File destination = new File(cache, filename);
                if (destination.length() == contents.length
                        && Arrays.equals(Files.readAllBytes(destination.toPath()), contents)) return false;
                File temporary = File.createTempFile("download-", ".tmp", cache);
                try {
                    Files.write(temporary.toPath(), contents);
                    Files.move(temporary.toPath(), destination.toPath(),
                            StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } finally {
                    Files.deleteIfExists(temporary.toPath());
                }
                return true;
            } catch (IOException error) {
                failure = error;
            }
        }
        throw failure == null ? new IOException("Ссылка на расписание отсутствует") : failure;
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
                if (!path.endsWith(".pdf") && !path.endsWith(".png")) continue;
                LocalDate date = dateIn(path.substring(path.lastIndexOf('/') + 1));
                if (date == null) date = dateIn(labels);
                boolean scheduleFile = PUBLISHED_IMAGE.matcher(path).matches()
                        || SCHEDULE_TITLE.matcher(path + " " + labels).find();
                boolean inSchedule = SCHEDULE_PAGE.equals(page.toString())
                        && path.startsWith("/netcat_files/");
                if ((!inSchedule && !scheduleFile) || date == null) {
                    LocalDate nearby = nearbyDate(html, tags.start());
                    if (nearby != null) {
                        // Context qualifies an image and supplies a date only when its own metadata omits one.
                        scheduleFile = true;
                        if (date == null) date = nearby;
                    }
                }
                if (date == null) date = dateIn(path);
                if (date == null || (!inSchedule && !scheduleFile)) continue;
                String filename = date + path.substring(path.length() - 4);
                files.computeIfAbsent(filename, unused -> new LinkedHashSet<>()).add(url);
            }
        }
        return files;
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

    private static byte[] fetch(URI address, int limit) throws IOException {
        try {
            return read(address, limit);
        } catch (java.net.SocketTimeoutException timeout) {
            return read(address, limit);
        }
    }

    private static byte[] read(URI address, int limit) throws IOException {
        for (int redirect = 0; redirect <= 3; redirect++) {
            HttpURLConnection connection = (HttpURLConnection) address.toURL().openConnection();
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
                    for (int count; (count = input.read(buffer)) != -1; ) {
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
