package ru.chehtk.schedule;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ReleaseUpdate {
    private static final String REPOSITORY = "Obsid-core/ChehtkSchedule";
    private static final Pattern VERSION = Pattern.compile("[vV]?(\\d{1,9})\\.(\\d{1,9})\\.(\\d{1,9})");
    final String tag;
    final String url;
    final boolean newer;

    ReleaseUpdate(String tag, String currentVersion) {
        this.tag = tag;
        this.url = "https://github.com/" + REPOSITORY + "/releases/tag/" + tag;
        this.newer = compareVersions(tag, currentVersion) > 0;
    }

    static ReleaseUpdate latest(String currentVersion) throws IOException {
        URL url = new URL("https://api.github.com/repos/" + REPOSITORY + "/releases/latest");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(8000);
        connection.setRequestProperty("Accept", "application/vnd.github+json");
        try {
            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) {
                throw new IOException("GitHub release request failed: HTTP " + status);
            }
            StringBuilder json = new StringBuilder();
            try (InputStreamReader reader = new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8)) {
                char[] buffer = new char[4096];
                int count;
                while ((count = reader.read(buffer)) != -1) {
                    if (json.length() + count > 524288) throw new IOException("GitHub release response is too large");
                    json.append(buffer, 0, count);
                }
            }
            return new ReleaseUpdate(new JSONObject(json.toString()).getString("tag_name"), currentVersion);
        } catch (JSONException | IllegalArgumentException invalid) {
            throw new IOException("Invalid GitHub release version", invalid);
        } finally {
            connection.disconnect();
        }
    }

    static int compareVersions(String first, String second) {
        Matcher left = VERSION.matcher(first);
        Matcher right = VERSION.matcher(second);
        if (!left.matches() || !right.matches()) throw new IllegalArgumentException("Expected a release version");
        for (int component = 1; component <= 3; component++) {
            int order = Integer.compare(Integer.parseInt(left.group(component)), Integer.parseInt(right.group(component)));
            if (order != 0) return order;
        }
        return 0;
    }
}
