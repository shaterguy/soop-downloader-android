package com.shaterguy.soopdownloader;

import android.content.Context;
import android.net.Uri;
import android.os.SystemClock;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Test-process HTTPS responses for our own two-second video and its download grants. */
final class VodFixture implements AutoCloseable {
    static final String ALLOWED = "900000000001", DENIED = "900000000002",
            REVOKED = "900000000003", SLOW = "900000000004", ACCOUNT_DENIED = "900000000005";
    private static final String API = "https://vod.sooplive.com/api/chk_download_auth.php";
    private static final String MEDIA = "vod-fixture.sooplive.com";
    private static final String CATCH_API = "https://api.m.sooplive.com/station/video/a/catchview";
    private static final String CATCH = "https://vod.sooplive.com/player/206449237/catch";
    private static final String STORY = "https://vod.sooplive.com/player/793663/catchstory?o=1&o=3";
    private static volatile VodFixture active;
    private static boolean installed;
    final List<String> requests = Collections.synchronizedList(new ArrayList<>());
    volatile boolean apiSawTestCookie, mediaSawCookie;
    volatile boolean grantAfterLogin;
    private final byte[] video, catchVideo;

    VodFixture(Context testContext) throws IOException {
        this(testContext, false);
    }

    VodFixture(Context testContext, boolean localCatches) throws IOException {
        video = readAsset(testContext, "vod-sample.mp4");
        catchVideo = localCatches ? readAsset(testContext, "catch-sample.mp4") : null;
        install();
        active = this;
    }

    private static byte[] readAsset(Context context, String name) throws IOException {
        try (InputStream in = context.getAssets().open(name);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            return out.toByteArray();
        }
    }

    private static synchronized void install() throws IOException {
        if (installed) return;
        // A URL constructed with this context inherits Android's original HTTPS handler.
        URL nativeHttps = new URL(API);
        URL.setURLStreamHandlerFactory(protocol -> !"https".equals(protocol) ? null : new URLStreamHandler() {
            @Override protected URLConnection openConnection(URL url) throws IOException {
                VodFixture current = active;
                String address = url.toString();
                if (current != null && (API.equals(address) || MEDIA.equals(url.getHost())
                        || (current.catchVideo != null && (CATCH.equals(address)
                        || STORY.equals(address) || CATCH_API.equals(address))))) {
                    return current.new Connection(url);
                }
                return new URL(nativeHttps, url.toString()).openConnection();
            }
        });
        installed = true;
    }

    @Override public void close() { active = null; }

    private final class Connection extends HttpURLConnection {
        private final ByteArrayOutputStream post = new ByteArrayOutputStream();
        private byte[] body;
        private boolean slow;
        private String location;

        Connection(URL url) { super(url); }
        @Override public OutputStream getOutputStream() { return post; }
        @Override public void disconnect() {}
        @Override public boolean usingProxy() { return false; }
        @Override public void connect() throws IOException {
            if (body != null) return;
            String cookie = getRequestProperty("Cookie");
            String address = url.toString();
            if (STORY.equals(address)) {
                location = CATCH;
                body = new byte[0];
                return;
            }
            if (CATCH.equals(address)) {
                body = new byte[0];
                return;
            }
            if (CATCH_API.equals(address)) {
                String json = "{\"result\":1,\"data\":[{\"title_no\":206449237,\"title\":\"테스트 캐치\","
                        + "\"files\":[{\"file_order\":1,\"duration\":46000,\"file\":\"https://" + MEDIA + "/catch.mp4\"}]}]}";
                body = json.getBytes(StandardCharsets.UTF_8);
                return;
            }
            if (MEDIA.equals(url.getHost())) {
                if (cookie != null) mediaSawCookie = true;
                requests.add(url.getPath());
                slow = url.getPath().startsWith("/" + SLOW + "/");
                body = "/catch.mp4".equals(url.getPath()) ? catchVideo : video;
                return;
            }
            if (cookie != null && cookie.contains("soop_vod_fixture=local")) apiSawTestCookie = true;
            Uri form = Uri.parse("https://localhost/?" + post.toString("UTF-8"));
            String work = form.getQueryParameter("szWork");
            String id = form.getQueryParameter("nTitleNo");
            requests.add(work);
            String json;
            if ("CHK".equals(work)) {
                json = DENIED.equals(id) && !grantAfterLogin ? "{\"RESULT\":1,\"DOWN\":0}" : "{\"RESULT\":1,\"DOWN\":1}";
                if (ACCOUNT_DENIED.equals(id)) json = "{\"RESULT\":-2,\"MSG\":\"다운로드 권한이 없습니다.\"}";
            } else if ("LIST".equals(work)) {
                json = "{\"FILE_LIST\":[" + part(2) + "," + part(1) + "]}";
            } else if ("DOWN_URL".equals(work)) {
                String order = form.getQueryParameter("nFileOrder");
                if (!"original".equals(form.getQueryParameter("szFileLevel"))
                        || !("part " + order + ".mp4").equals(form.getQueryParameter("szFileName"))) {
                    throw new IOException("Incorrect download selection");
                }
                json = REVOKED.equals(id) && "2".equals(order) ? "{\"RESULT\":-1}"
                        : "{\"DOWN_URL\":\"https://" + MEDIA + "/" + id + "/" + order + ".mp4\"}";
            } else throw new IOException("Unexpected operation");
            body = json.getBytes(StandardCharsets.UTF_8);
        }
        @Override public String getHeaderField(String name) { return "Location".equalsIgnoreCase(name) ? location : null; }
        @Override public int getResponseCode() throws IOException { connect(); return location == null ? HTTP_OK : HTTP_MOVED_TEMP; }
        @Override public long getContentLengthLong() { return body.length; }
        @Override public InputStream getInputStream() throws IOException {
            connect();
            if (!slow) return new ByteArrayInputStream(body);
            return new ByteArrayInputStream(body) {
                @Override public synchronized int read(byte[] data, int off, int len) {
                    SystemClock.sleep(40);
                    return super.read(data, off, Math.min(2, len));
                }
            };
        }
    }

    private static String part(int order) {
        return "{\"file_order\":" + order + ",\"file_name\":\"part " + order
                + ".mp4\",\"print_file_name\":\"테스트 VOD\",\"file_duration\":\"00:00:02\","
                + "\"file_low\":[{\"name\":\"sd\",\"label\":\"360p\"},{\"name\":\"original\"}]}";
    }
}
