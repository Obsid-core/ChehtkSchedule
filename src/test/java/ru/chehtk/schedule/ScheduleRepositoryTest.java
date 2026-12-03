package ru.chehtk.schedule;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.content.SharedPreferences;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

public final class ScheduleRepositoryTest {
    private static final LocalDate DATE = LocalDate.of(2026, 12, 3);
    private static final String PDF = DATE + ".pdf";
    private static final String PNG = DATE + ".png";

    @Rule public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test public void initialRefreshLoadsTheArchiveAndLaterChangesReportDates() throws IOException {
        Fixture fixture = new Fixture(temporaryFolder.newFolder());
        fixture.publish(PDF, pdf("first issue"));
        List<String> progress = new ArrayList<>();

        ScheduleRepository.Update initial = fixture.repository.refresh(progress::add);
        assertTrue(initial.complete);
        assertEquals(1, initial.days.size());
        assertEquals(DATE, initial.days.get(0).date);
        String originalRevision = initial.days.get(0).pdfRevision;
        assertNotEquals("-", originalRevision);
        assertEquals("-", initial.days.get(0).pngRevision);
        assertEquals(Set.of(), initial.changedDates);
        assertTrue(progress.stream().anyMatch(stage -> stage.contains("1 из 1")));
        assertEquals(pdf("first issue").length, fixture.repository.archiveSize());
        assertTrue(fixture.repository.lastChecked() > 0);

        ScheduleRepository.Update repeated = fixture.repository.refresh();
        assertEquals(Set.of(), repeated.changedDates);
        assertEquals(originalRevision, repeated.days.get(0).pdfRevision);

        fixture.publish(PDF, pdf("second issue"));
        fixture.publish("2026-12-04.pdf", pdf("next day"));
        ScheduleRepository.Update changed = fixture.repository.refresh();
        assertEquals(Set.of(DATE, DATE.plusDays(1)), changed.changedDates);
        assertEquals(DATE.plusDays(1), changed.days.get(0).date);
        assertNotEquals(originalRevision, changed.days.get(1).pdfRevision);
        assertEquals(originalRevision, initial.days.get(0).pdfRevision);
        assertArrayEquals(pdf("second issue"), Files.readAllBytes(changed.days.get(1).pdf.toPath()));
    }

    @Test public void resolvesTheCollegeDocumentPageAndMakesThePdfAvailableBeforeTheImage() throws IOException {
        Fixture fixture = new Fixture(temporaryFolder.newFolder());
        String detail = "/svedeniya-ob-obrazovatelnoy-organizatsii/dokumenty/raspisanie-03112026.html";
        String pdfLink = "/netcat_files/22/4/college-timetable.pdf";
        String pngLink = "/netcat_files/userfiles/03.12.2026.PNG";
        AtomicInteger pages = new AtomicInteger();
        List<List<ScheduleRepository.Day>> snapshots = new ArrayList<>();
        ScheduleRepository repository = new ScheduleRepository(fixture.cache, fixture.preferences,
                (address, limit, allowed) -> {
                    if (ScheduleRepository.SITE.equals(address.toString())) return new byte[0];
                    if (ScheduleRepository.SCHEDULE_PAGE.equals(address.toString())) {
                        return ("<h4>Расписание занятий 03.12.2026</h4><img src=\"" + pngLink
                                + "\"><a href=\"" + detail + "\" title=\"Расписание 03.12.2026\">Расписание</a>"
                                + "<a href=\"" + detail + "\">Расписание</a>"
                                + "<a href=\"/svedeniya-ob-obrazovatelnoy-organizatsii/dokumenty/rules.html\">Правила</a>")
                                .getBytes(StandardCharsets.UTF_8);
                    }
                    if (detail.equals(address.getPath())) {
                        pages.incrementAndGet();
                        return ("<a href=\"" + pdfLink + "\" download>Открыть файл</a>")
                                .getBytes(StandardCharsets.UTF_8);
                    }
                    if (pdfLink.equals(address.getPath())) return pdf("published PDF");
                    if (pngLink.equals(address.getPath())) {
                        assertEquals(1, snapshots.size());
                        assertNotNull(snapshots.get(0).get(0).pdf);
                        assertNull(snapshots.get(0).get(0).png);
                        return png();
                    }
                    throw new AssertionError("Unexpected request " + address);
                });

        ScheduleRepository.Update update = repository.refresh(message -> {}, snapshots::add, () -> true, null, false);
        assertTrue(update.complete);
        assertEquals(1, pages.get());
        assertEquals(2, snapshots.size());
        assertEquals(1, update.days.size());
        assertEquals(DATE, update.days.get(0).date);
        assertNotNull(update.days.get(0).pdf);
        assertNotNull(update.days.get(0).png);
        assertFalse(update.days.get(0).preferPng);
    }

    @Test public void manualRefreshRestoresDeletedCopiesAndPublishesThemToTheArchive() throws IOException {
        Fixture fixture = new Fixture(temporaryFolder.newFolder());
        fixture.publish(PDF, pdf("published PDF"));
        fixture.publish(PNG, png());
        fixture.repository.refresh();
        fixture.repository.clearArchive();

        assertTrue(fixture.repository.refresh().days.isEmpty());
        List<List<ScheduleRepository.Day>> visible = new ArrayList<>();
        ScheduleRepository.Update restored = fixture.repository.refresh(message -> {}, visible::add, () -> true, null, true);
        assertTrue(restored.complete);
        assertEquals(2, visible.size());
        assertNotNull(restored.days.get(0).pdf);
        assertNotNull(restored.days.get(0).png);
        assertEquals(pdf("published PDF").length + png().length, fixture.repository.archiveSize());
    }

    @Test public void retainedCopySurvivesNetworkAndCorruptResponsesThenUpdateCanRetry() throws IOException {
        Fixture fixture = new Fixture(temporaryFolder.newFolder());
        byte[] retained = pdf("valid");
        fixture.publish(PDF, retained);
        fixture.repository.refresh();

        fixture.unavailable = true;
        assertThrows(IOException.class, fixture.repository::refresh);
        fixture.unavailable = false;
        fixture.publish(PDF, "<html>Not a PDF</html>".getBytes(StandardCharsets.UTF_8));
        IOException corrupt = assertThrows(IOException.class, fixture.repository::refresh);
        assertTrue(corrupt.getMessage().contains(PDF));
        assertArrayEquals(retained, Files.readAllBytes(fixture.repository.load().get(0).pdf.toPath()));

        fixture.publish(PDF, pdf("repaired"));
        assertTrue(fixture.repository.refresh().complete);
        assertArrayEquals(pdf("repaired"), Files.readAllBytes(fixture.repository.load().get(0).pdf.toPath()));
    }

    @Test public void emptyPublicationAndPartialFailureAreDistinguished() throws IOException {
        Fixture fixture = new Fixture(temporaryFolder.newFolder());
        IOException empty = assertThrows(IOException.class, fixture.repository::refresh);
        assertTrue(empty.getMessage().contains("не найдены"));

        fixture.publish(PDF, pdf("valid"));
        fixture.publish(PNG, new byte[]{1, 2, 3});
        ScheduleRepository.Update partial = fixture.repository.refresh();
        assertFalse(partial.complete);
        assertTrue(partial.problem.contains(PNG));
        assertNotNull(partial.days.get(0).pdf);
        assertNull(partial.days.get(0).png);
    }

    @Test public void deletionKeepsOtherFormatsAndOnlyNewlyPublishedBytesRestoreTheDocument() throws IOException {
        Fixture fixture = new Fixture(temporaryFolder.newFolder());
        fixture.publish(PDF, pdf("old"));
        fixture.publish(PNG, png());
        fixture.repository.refresh();

        fixture.repository.deleteDocument(DATE, "pdf");
        ScheduleRepository reopened = new ScheduleRepository(fixture.cache, fixture.preferences, fixture::read);
        ScheduleRepository.Update suppressed = reopened.refresh();
        assertTrue(suppressed.complete);
        assertNull(suppressed.days.get(0).pdf);
        assertNotNull(suppressed.days.get(0).png);
        assertEquals(png().length, reopened.archiveSize());

        fixture.publish(PDF, pdf("new"));
        ScheduleRepository.Update republished = reopened.refresh();
        assertNotNull(republished.days.get(0).pdf);
        assertEquals(Set.of(DATE), republished.changedDates);
    }

    @Test public void clearArchiveAndClearTemporaryDownloadsRespectTheirOwnFiles() throws IOException {
        Fixture fixture = new Fixture(temporaryFolder.newFolder());
        fixture.publish(PDF, pdf("valid"));
        fixture.repository.refresh();
        File download = scratch(fixture.cache, "download-123.tmp");
        File unknown = scratch(fixture.cache, "other-file");

        fixture.repository.clearTemporaryCache();
        assertFalse(download.exists());
        assertTrue(unknown.exists());
        assertEquals(1, fixture.repository.load().size());

        download = scratch(fixture.cache, "download-456.tmp");
        fixture.repository.clearArchive();
        assertTrue(download.exists());
        assertTrue(unknown.exists());
        assertEquals(0, fixture.repository.archiveSize());
        assertTrue(fixture.repository.refresh().days.isEmpty());
    }

    @Test public void aNetworkPolicyChangeStopsUnpublishedDocuments() throws IOException {
        Fixture fixture = new Fixture(temporaryFolder.newFolder());
        fixture.publish(PDF, pdf("valid"));
        AtomicBoolean permission = new AtomicBoolean(true);
        AtomicInteger requests = new AtomicInteger();
        ScheduleRepository repository = new ScheduleRepository(fixture.cache, fixture.preferences, (address, limit, allowed) -> {
            requests.incrementAndGet();
            byte[] contents = fixture.read(address, limit, allowed);
            if (address.getPath().endsWith(PDF)) permission.set(false);
            return contents;
        });

        assertThrows(IOException.class, () -> repository.refresh(permission::get));
        assertEquals(3, requests.get());
        assertTrue(repository.load().isEmpty());
        assertEquals(0, repository.lastChecked());
    }

    @Test(timeout = 5000) public void clearArchiveSerializesWithAnotherInstancesRefresh() throws Exception {
        Fixture fixture = new Fixture(temporaryFolder.newFolder());
        fixture.publish(PDF, pdf("valid"));
        CountDownLatch downloading = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ScheduleRepository downloader = new ScheduleRepository(fixture.cache, fixture.preferences, (address, limit, allowed) -> {
            if (address.getPath().endsWith(PDF)) {
                downloading.countDown();
                try {
                    if (!release.await(3, TimeUnit.SECONDS)) throw new IOException("Fixture download timed out");
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                    throw new IOException(stopped);
                }
            }
            return fixture.read(address, limit, allowed);
        });
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<ScheduleRepository.Update> refresh = workers.submit(() -> downloader.refresh());
            assertTrue(downloading.await(2, TimeUnit.SECONDS));
            assertTrue(fixture.repository.load().isEmpty());
            Future<Void> clearing = workers.submit(() -> {
                fixture.repository.clearArchive();
                return null;
            });
            release.countDown();
            assertEquals(1, refresh.get(2, TimeUnit.SECONDS).days.size());
            clearing.get(2, TimeUnit.SECONDS);
            assertTrue(fixture.repository.refresh().days.isEmpty());
        } finally {
            workers.shutdownNow();
        }
    }

    private static File scratch(File directory, String filename) throws IOException {
        File file = new File(directory, filename);
        Files.write(file.toPath(), new byte[]{1});
        return file;
    }

    // The repository validates the file envelope. Rendering and parsing are separate operations.
    private static byte[] pdf(String marker) {
        return ("%PDF-1.4\n" + marker + "\n%%EOF\n").getBytes(StandardCharsets.US_ASCII);
    }

    private static byte[] png() {
        return new byte[]{(byte) 137, 80, 78, 71, 13, 10, 26, 10, 0, 0, 0, 0, 73, 69, 78, 68, (byte) 174, 66, 96, (byte) 130};
    }

    private static final class Fixture {
        final File cache;
        final SharedPreferences preferences = inMemoryPreferences();
        final ScheduleRepository repository;
        final Map<String, byte[]> publications = new HashMap<>();
        boolean unavailable;

        Fixture(File cache) {
            this.cache = cache;
            repository = new ScheduleRepository(cache, preferences, this::read);
        }

        void publish(String filename, byte[] document) {
            publications.put(filename, document);
        }

        byte[] read(URI address, int limit, BooleanSupplier allowed) throws IOException {
            if (unavailable) throw new IOException("Сеть недоступна");
            if (ScheduleRepository.SITE.equals(address.toString())) return new byte[0];
            if (ScheduleRepository.SCHEDULE_PAGE.equals(address.toString())) {
                StringBuilder html = new StringBuilder();
                for (String filename : publications.keySet()) {
                    html.append("<a href=\"/netcat_files/").append(filename).append("\">").append(filename).append("</a>");
                }
                return html.toString().getBytes(StandardCharsets.UTF_8);
            }
            String path = address.getPath();
            byte[] contents = publications.get(path.substring(path.lastIndexOf('/') + 1));
            if (contents == null) throw new IOException("Файл недоступен");
            return contents;
        }
    }

    private static SharedPreferences inMemoryPreferences() {
        Map<String, Object> values = new HashMap<>();
        return (SharedPreferences) Proxy.newProxyInstance(SharedPreferences.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getString", "getBoolean", "getLong" -> values.getOrDefault(args[0], args[1]);
                    case "edit" -> editor(values);
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static SharedPreferences.Editor editor(Map<String, Object> values) {
        Map<String, Object> pending = new HashMap<>();
        return (SharedPreferences.Editor) Proxy.newProxyInstance(SharedPreferences.Editor.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.Editor.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "putString", "putBoolean", "putLong", "remove" -> {
                        pending.put((String) args[0], args.length > 1 ? args[1] : null);
                        yield proxy;
                    }
                    case "apply", "commit" -> {
                        pending.forEach((key, value) -> {
                            if (value == null) values.remove(key);
                            else values.put(key, value);
                        });
                        yield "commit".equals(method.getName()) ? true : null;
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
