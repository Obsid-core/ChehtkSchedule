package ru.chehtk.schedule;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStreamReader;
import java.math.BigInteger;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class GitHubUpdates {
    private static final Pattern VERSION = Pattern.compile(
            "[vV]?([0-9]+(?:\\.[0-9]+)*)(?:\\+[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?");
    private static final int TIMEOUT_MS = 6_000;
    private static final int MAX_RESPONSE_CHARS = 1_048_576;

    enum Status {
        UNCONFIGURED, LATEST, UPDATE_AVAILABLE, RELEASE_UNAVAILABLE, RATE_LIMITED,
        UNSUPPORTED_VERSION, CONNECTION_FAILED, GITHUB_FAILED
    }

    static final class Result {
        final Status status;
        final String version;
        final String releaseUrl;

        Result(Status status) {
            this(status, null, null);
        }

        private Result(Status status, String version, String releaseUrl) {
            this.status = status;
            this.version = version;
            this.releaseUrl = releaseUrl;
        }
    }

    static Result check(String repository, String installedVersion) {
        if (repository.isEmpty()) return new Result(Status.UNCONFIGURED);
        HttpURLConnection connection = null;
        try {
            URI api = URI.create("https://api.github.com/repos/" + repository + "/releases/latest");
            connection = (HttpURLConnection) api.toURL().openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("X-GitHub-Api-Version", "2026-03-10");
            connection.setRequestProperty("User-Agent", "ChehtkSchedule/" + installedVersion);

            int code = connection.getResponseCode();
            if (code == HttpURLConnection.HTTP_NOT_FOUND) return new Result(Status.RELEASE_UNAVAILABLE);
            if (code == 429 || (code == HttpURLConnection.HTTP_FORBIDDEN
                    && ("0".equals(connection.getHeaderField("X-RateLimit-Remaining"))
                    || connection.getHeaderField("Retry-After") != null))) {
                return new Result(Status.RATE_LIMITED);
            }
            if (code != HttpURLConnection.HTTP_OK) return new Result(Status.GITHUB_FAILED);
            StringBuilder response = new StringBuilder();
            try (InputStreamReader input = new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8)) {
                char[] buffer = new char[4096];
                for (int count; (count = input.read(buffer)) != -1;) {
                    if (response.length() + count > MAX_RESPONSE_CHARS) return new Result(Status.GITHUB_FAILED);
                    response.append(buffer, 0, count);
                }
            }
            return readRelease(repository, installedVersion, response.toString());
        } catch (IOException failure) {
            return new Result(Status.CONNECTION_FAILED);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    static Result readRelease(String repository, String installedVersion, String response) {
        String tag;
        try {
            JSONObject release = new JSONObject(response);
            if (release.optBoolean("draft") || release.optBoolean("prerelease")) {
                return new Result(Status.RELEASE_UNAVAILABLE);
            }
            if (!(release.get("tag_name") instanceof String tagName)) return new Result(Status.GITHUB_FAILED);
            tag = tagName;
        } catch (JSONException invalidResponse) {
            return new Result(Status.GITHUB_FAILED);
        }
        String[] installed = versionParts(installedVersion);
        String[] published = versionParts(tag);
        if (installed == null || published == null) return new Result(Status.UNSUPPORTED_VERSION);
        for (int i = 0; i < Math.max(installed.length, published.length); i++) {
            BigInteger current = i < installed.length ? new BigInteger(installed[i]) : BigInteger.ZERO;
            BigInteger next = i < published.length ? new BigInteger(published[i]) : BigInteger.ZERO;
            int comparison = next.compareTo(current);
            if (comparison > 0) {
                String releaseUrl = "https://github.com/" + repository + "/releases/tag/" + tag.replace("+", "%2B");
                return new Result(Status.UPDATE_AVAILABLE, tag, releaseUrl);
            }
            if (comparison < 0) break;
        }
        return new Result(Status.LATEST);
    }

    private static String[] versionParts(String version) {
        if (version.length() > 128) return null;
        Matcher match = VERSION.matcher(version);
        return match.matches() ? match.group(1).split("\\.") : null;
    }

    private GitHubUpdates() {}
}
