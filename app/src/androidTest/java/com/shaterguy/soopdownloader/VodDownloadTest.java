package com.shaterguy.soopdownloader;

import android.Manifest;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.*;
import android.database.Cursor;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.test.InstrumentationTestCase;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.widget.Button;
import android.widget.EditText;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.nio.ByteBuffer;
import java.util.Arrays;

public final class VodDownloadTest extends InstrumentationTestCase {
    private Context context;
    private SharedPreferences prefs;
    private VodFixture fixture;
    private Activity main;

    @Override protected void setUp() throws Exception {
        super.setUp();
        context = getInstrumentation().getTargetContext();
        prefs = context.getSharedPreferences(DownloadService.PREFS, 0);
        assertTrue(prefs.edit().clear().putInt(DownloadService.LIMIT, 1).commit());
        fixture = new VodFixture(getInstrumentation().getContext());
        if (Build.VERSION.SDK_INT >= 33) getInstrumentation().getUiAutomation()
                .grantRuntimePermission(context.getPackageName(), Manifest.permission.POST_NOTIFICATIONS);
        getInstrumentation().runOnMainSync(() -> {
            CookieManager cookies = CookieManager.getInstance();
            cookies.setCookie("https://api.m.sooplive.com/station/video/a/view",
                    "soop_vod_fixture=local; Domain=.sooplive.com; Path=/; Secure");
            cookies.setCookie("https://api.m.sooplive.com/station/video/a/view",
                    "soop_age_fixture=; Domain=.sooplive.com; Path=/; Max-Age=0; Secure");
            cookies.flush();
        });
    }

    @Override protected void tearDown() throws Exception {
        try {
            if (main != null) getInstrumentation().runOnMainSync(main::finish);
            context.stopService(new Intent(context, DownloadService.class));
            JSONArray history = new JSONArray(prefs.getString("history", "[]"));
            for (int i = 0; i < history.length(); i++) {
                context.getContentResolver().delete(Uri.parse(history.getJSONObject(i).getString("uri")), null, null);
            }
            getInstrumentation().runOnMainSync(() -> {
                CookieManager cookies = CookieManager.getInstance();
                cookies.setCookie("https://api.m.sooplive.com/station/video/a/view",
                        "soop_vod_fixture=; Domain=.sooplive.com; Path=/; Max-Age=0; Secure");
                cookies.setCookie("https://api.m.sooplive.com/station/video/a/view",
                        "soop_age_fixture=; Domain=.sooplive.com; Path=/; Max-Age=0; Secure");
                cookies.flush();
            });
        } finally {
            fixture.close();
            super.tearDown();
        }
    }

    public void testSharedMobileVodPublishesBothPartsWithAudio() throws Exception {
        share(VodFixture.ALLOWED);
        awaitFinished(VodFixture.ALLOWED);
        verifySaved(VodFixture.ALLOWED);
        assertEquals(Arrays.asList("VIEW:" + VodFixture.ALLOWED, "/" + VodFixture.ALLOWED + "/1.mp4",
                "/" + VodFixture.ALLOWED + "/2.mp4"), fixture.requests);
        assertTrue("SOOP playback API receives its URL-scoped session", fixture.apiSawTestCookie);
        assertFalse("Media origin must never receive login cookies", fixture.mediaSawCookie);
    }

    public void testClipboardPasteAndDownloadPublishesVod() throws Exception {
        main = getInstrumentation().startActivitySync(new Intent(context, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        long until = SystemClock.elapsedRealtime() + 15000;
        while (!main.hasWindowFocus() && SystemClock.elapsedRealtime() < until) SystemClock.sleep(50);
        getInstrumentation().runOnMainSync(() -> {
            main.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("SOOP",
                    "https://vod.sooplive.co.kr/player/" + VodFixture.ALLOWED + "?from=share"));
            View tree = main.getWindow().getDecorView();
            find(tree, Button.class, "붙여넣기").performClick();
            assertTrue(find(tree, EditText.class, null).getText().toString().contains(VodFixture.ALLOWED));
            find(tree, Button.class, "다운로드").performClick();
        });
        awaitFinished(VodFixture.ALLOWED);
        verifySaved(VodFixture.ALLOWED);
    }

    public void testAgeRestrictedShareNeverSavesReturnedAllAgesParts() throws Exception {
        share(VodFixture.DENIED);
        awaitFinished(VodFixture.DENIED);
        assertEquals(Arrays.asList("VIEW:" + VodFixture.DENIED), fixture.requests);
        assertTrue(prefs.getString("phase", "").contains("로그인 또는 본인 확인"));
        verifyNothingSaved();
    }

    public void testRetryAfterLoginChecksTheSameSharedVodAgain() throws Exception {
        String url = "https://vod.sooplive.com/player/" + VodFixture.DENIED;
        share(VodFixture.DENIED);
        awaitFinished(VodFixture.DENIED);
        assertEquals(url, prefs.getString("accountRetryUrl", ""));
        share(VodFixture.ALLOWED);
        awaitFinished(VodFixture.ALLOWED);
        verifySaved(VodFixture.ALLOWED);
        assertEquals(url, prefs.getString("accountRetryUrl", ""));
        JSONArray history = new JSONArray(prefs.getString("history", "[]"));
        context.getContentResolver().delete(Uri.parse(history.getJSONObject(0).getString("uri")), null, null);
        assertTrue(prefs.edit().putString("history", "[]").commit());
        fixture.requests.clear();
        main = getInstrumentation().startActivitySync(new Intent(context, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        Instrumentation.ActivityMonitor login = new Instrumentation.ActivityMonitor() {
            @Override public Instrumentation.ActivityResult onStartActivity(Intent intent) {
                if (intent.getComponent() == null || !SoopLoginActivity.class.getName().equals(
                        intent.getComponent().getClassName())) return null;
                assertEquals(url, intent.getStringExtra(SoopLoginActivity.RETRY_URL));
                CookieManager cookies = CookieManager.getInstance();
                cookies.setCookie("https://api.m.sooplive.com/station/video/a/view",
                        "soop_age_fixture=verified; Domain=.sooplive.com; Path=/; Secure");
                cookies.flush();
                return new Instrumentation.ActivityResult(Activity.RESULT_OK,
                        new Intent().putExtra(SoopLoginActivity.RETRY_URL, url));
            }
        };
        getInstrumentation().addMonitor(login);
        try {
            getInstrumentation().waitForIdleSync();
            getInstrumentation().runOnMainSync(() -> {
                View tree = main.getWindow().getDecorView();
                find(tree, EditText.class, null).setText("https://vod.sooplive.com/player/" + VodFixture.ALLOWED);
                Button retry = find(tree, Button.class, "로그인 후 이 영상 다시 시도 · " + VodFixture.DENIED);
                assertEquals(View.VISIBLE, retry.getVisibility());
                retry.performClick();
            });
            long deadline = SystemClock.elapsedRealtime() + 30000;
            while ("[]".equals(prefs.getString("history", "[]")) && SystemClock.elapsedRealtime() < deadline)
                SystemClock.sleep(100);
            awaitFinished(VodFixture.DENIED);
            verifySaved(VodFixture.DENIED);
            assertTrue("The new login session must reach the repeated playback request", fixture.apiSawAgeCookie);
            assertFalse(fixture.mediaSawCookie);
            assertEquals(Arrays.asList("VIEW:" + VodFixture.DENIED, "/" + VodFixture.DENIED + "/1.mp4",
                    "/" + VodFixture.DENIED + "/2.mp4"), fixture.requests);
            assertEquals("", prefs.getString("accountRetryUrl", ""));
        } finally {
            getInstrumentation().removeMonitor(login);
        }
    }

    public void testUnavailableVodDoesNotPretendThatLoggingInFixesIt() throws Exception {
        share(VodFixture.UNAVAILABLE);
        awaitFinished(VodFixture.UNAVAILABLE);
        assertEquals(Arrays.asList("VIEW:" + VodFixture.UNAVAILABLE), fixture.requests);
        assertTrue(prefs.getString("phase", "").contains("응답 코드 -6205"));
        assertEquals("", prefs.getString("accountRetryUrl", ""));
        verifyNothingSaved();
    }

    public void testWrongVideoResponseNeverRequestsMedia() throws Exception {
        share(VodFixture.MISMATCH);
        awaitFinished(VodFixture.MISMATCH);
        assertEquals(Arrays.asList("VIEW:" + VodFixture.MISMATCH), fixture.requests);
        assertTrue(prefs.getString("phase", "").contains("요청한 영상과 서버 응답이 일치하지 않습니다"));
        verifyNothingSaved();
    }

    public void testStreamFailureBetweenPartsDiscardsPartialFile() throws Exception {
        share(VodFixture.REVOKED);
        awaitFinished(VodFixture.REVOKED);
        assertEquals(Arrays.asList("VIEW:" + VodFixture.REVOKED, "/" + VodFixture.REVOKED + "/1.mp4",
                "/" + VodFixture.REVOKED + "/2.mp4"), fixture.requests);
        verifyNothingSaved();
    }

    public void testHlsMasterAndByteRangesPublishBothPartsWithAudio() throws Exception {
        share(VodFixture.HLS);
        awaitFinished(VodFixture.HLS);
        verifySaved(VodFixture.HLS);
        String first = "/" + VodFixture.HLS + "/1/", second = "/" + VodFixture.HLS + "/2/";
        assertEquals(Arrays.asList("VIEW:" + VodFixture.HLS,
                first + "master.smil/manifest.m3u8", first + "original.m3u8",
                first + "media.mp4", first + "media.mp4",
                second + "master.smil/manifest.m3u8", second + "original.m3u8",
                second + "media.mp4", second + "media.mp4"), fixture.requests);
        assertTrue(fixture.apiSawTestCookie);
        assertFalse(fixture.mediaSawCookie);
    }

    public void testHighestQualityFailureNeverDownloadsLowerVariant() throws Exception {
        share(VodFixture.BEST_FAIL);
        awaitFinished(VodFixture.BEST_FAIL);
        String first = "/" + VodFixture.BEST_FAIL + "/1/";
        assertEquals(Arrays.asList("VIEW:" + VodFixture.BEST_FAIL,
                first + "master.smil/manifest.m3u8", first + "original.m3u8"), fixture.requests);
        assertTrue(prefs.getString("phase", "").contains("HTTP 500"));
        verifyNothingSaved();
    }

    public void testCancelActiveVodStartsQueuedVod() throws Exception {
        share(VodFixture.SLOW);
        long deadline = SystemClock.elapsedRealtime() + 45000;
        while (!fixture.requests.contains("/" + VodFixture.SLOW + "/1.mp4") && SystemClock.elapsedRealtime() < deadline)
            SystemClock.sleep(50);
        String first = prefs.getString("activeJobId", "");
        assertFalse(first.isEmpty());
        share(VodFixture.ALLOWED);
        deadline = SystemClock.elapsedRealtime() + 15000;
        while (prefs.getInt("queued", 0) != 1 && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(50);
        assertEquals(1, prefs.getInt("queued", 0));
        context.startService(new Intent(context, DownloadService.class).setAction(DownloadService.CANCEL)
                .putExtra("jobId", first));
        awaitFinished(VodFixture.ALLOWED);
        verifySaved(VodFixture.ALLOWED);
    }

    private void share(String id) {
        Intent share = new Intent(Intent.ACTION_SEND).setPackage(context.getPackageName()).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, "SOOP VOD 공유\nhttps://m.sooplive.co.kr/video/" + id + "?source=test")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        assertEquals(ShareActivity.class.getName(), context.getPackageManager().resolveActivity(share, 0).activityInfo.name);
        context.startActivity(share);
    }

    private void awaitFinished(String id) {
        long deadline = SystemClock.elapsedRealtime() + 120000;
        String canonical = "https://vod.sooplive.com/player/" + id;
        while (SystemClock.elapsedRealtime() < deadline) {
            if (canonical.equals(prefs.getString("lastUrl", "")) && !DownloadService.alive
                    && !prefs.getBoolean("busy", false)) return;
            SystemClock.sleep(100);
        }
        fail("Download did not finish: " + prefs.getString("phase", "") + " " + fixture.requests);
    }

    private void verifySaved(String id) throws Exception {
        JSONArray history = new JSONArray(prefs.getString("history", "[]"));
        assertEquals(prefs.getString("phase", ""), 1, history.length());
        JSONObject entry = history.getJSONObject(0);
        assertEquals("https://vod.sooplive.com/player/" + id, entry.getString("url"));
        Uri uri = Uri.parse(entry.getString("uri"));
        try (Cursor c = context.getContentResolver().query(uri, new String[]{"is_pending", "_size", "relative_path"},
                null, null, null)) {
            assertNotNull(c); assertTrue(c.moveToFirst());
            assertEquals(0, c.getInt(0));
            assertEquals(entry.getLong("bytes"), c.getLong(1));
            assertEquals("Movies/SOOP Downloader/", c.getString(2));
        }
        MediaExtractor media = new MediaExtractor();
        try {
            media.setDataSource(context, uri, null);
            assertEquals(2, media.getTrackCount());
            boolean audio = false, video = false;
            for (int i = 0; i < media.getTrackCount(); i++) {
                MediaFormat format = media.getTrackFormat(i);
                if (format.getString(MediaFormat.KEY_MIME).startsWith("video/")) {
                    assertEquals(320, format.getInteger(MediaFormat.KEY_WIDTH));
                    assertEquals(180, format.getInteger(MediaFormat.KEY_HEIGHT));
                    video = true;
                } else if (format.getString(MediaFormat.KEY_MIME).startsWith("audio/")) audio = true;
                long duration = format.getLong(MediaFormat.KEY_DURATION);
                assertTrue("Both two-second parts are present", duration > 3800000 && duration < 4500000);
                media.selectTrack(i);
                assertTrue(media.readSampleData(ByteBuffer.allocate(32768), 0) > 0);
                media.unselectTrack(i);
            }
            assertTrue(video && audio);
        } finally { media.release(); }
    }

    private void verifyNothingSaved() throws Exception {
        assertEquals(0, new JSONArray(prefs.getString("history", "[]")).length());
        assertEquals("{}", prefs.getString("pendingUris", "{}"));
        File[] temporary = new File(context.getCacheDir(), "download").listFiles();
        assertTrue(temporary == null || temporary.length == 0);
        try (Cursor c = context.getContentResolver().query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                new String[]{"_id"}, "_display_name LIKE ?", new String[]{"테스트 VOD%"}, null)) {
            assertNotNull(c); assertEquals(0, c.getCount());
        }
    }

    private static <T extends View> T find(View root, Class<T> type, String title) {
        if (type.isInstance(root) && (title == null || title.contentEquals(((Button) root).getText()))) return type.cast(root);
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                T match = find(group.getChildAt(i), type, title);
                if (match != null) return match;
            }
        }
        return null;
    }
}
