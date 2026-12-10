package com.shaterguy.soopdownloader;

import android.content.Context;
import android.net.Uri;
import android.os.SystemClock;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Playback API and media responses for our own videos, including age-gated partial metadata. */
final class VodFixture implements AutoCloseable {
    static final String ALLOWED = "900000000001", DENIED = "900000000002",
            REVOKED = "900000000003", SLOW = "900000000004", UNAVAILABLE = "900000000005",
            HLS = "900000000006", BEST_FAIL = "900000000007", MISMATCH = "900000000008";
    private static final String API = "https://api.m.sooplive.com/station/video/a/view";
    private static final String LEGACY_API = "https://vod.sooplive.com/api/chk_download_auth.php";
    private static final String MEDIA = "vod-fixture.sooplive.com";
    private static final String CATCH_API = "https://api.m.sooplive.com/station/video/a/catchview";
    private static final String CATCH = "https://vod.sooplive.com/player/206449237/catch";
    private static final String STORY = "https://vod.sooplive.com/player/793663/catchstory?o=1&o=3";
    private static volatile VodFixture active;
    private static boolean installed;
    final List<String> requests = Collections.synchronizedList(new ArrayList<>());
    volatile boolean apiSawTestCookie, apiSawAgeCookie, mediaSawCookie;
    private final byte[] video, hlsVideo, catchVideo;

    VodFixture(Context testContext) throws IOException {
        this(testContext, false);
    }

    VodFixture(Context testContext, boolean localCatches) throws IOException {
        video = readAsset(testContext, "vod-sample.mp4");
        hlsVideo = readAsset(testContext, "vod-hls-sample.mp4");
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
        URL nativeHttps = new URL(API);
        URL.setURLStreamHandlerFactory(protocol -> !"https".equals(protocol) ? null : new URLStreamHandler() {
            @Override protected URLConnection openConnection(URL url) throws IOException {
                VodFixture current = active;
                String address = url.toString();
                if (current != null && (API.equals(address) || LEGACY_API.equals(address) || MEDIA.equals(url.getHost())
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
            responseCode = HTTP_OK;
            String cookie = getRequestProperty("Cookie");
            String address = url.toString();
            if (LEGACY_API.equals(address)) throw new IOException("The playback downloader must not request a download grant");
            if (STORY.equals(address)) {
                location = CATCH;
                responseCode = HTTP_MOVED_TEMP;
                body = new byte[0];
                return;
            }
            if (CATCH.equals(address)) {
                body = new byte[0];
                return;
            }
            if (CATCH_API.equals(address)) {
                if (cookie != null && cookie.contains("soop_vod_fixture=local")) apiSawTestCookie = true;
                String json = "{\"result\":1,\"data\":[{\"title_no\":206449237,\"title\":\"테스트 캐치\","
                        + "\"adult_status\":\"pass\",\"files\":[{\"file_order\":1,\"duration\":46000,"
                        + "\"file\":\"https://" + MEDIA + "/catch.mp4\"}]}]}";
                body = json.getBytes(StandardCharsets.UTF_8);
                return;
            }
            if (MEDIA.equals(url.getHost())) {
                if (cookie != null) mediaSawCookie = true;
                String path = url.getPath();
                requests.add(path);
                slow = path.startsWith("/" + SLOW + "/");
                if (path.equals("/" + REVOKED + "/2.mp4")) {
                    responseCode = HTTP_FORBIDDEN;
                    body = new byte[0];
                    return;
                }
                if (path.contains("/master.smil/")) {
                    String directory = path.substring(0, path.indexOf("/master.smil/"));
                    body = ("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=100000,RESOLUTION=160x90\n"
                            + "https://" + MEDIA + directory + "/low.m3u8\n"
                            + "#EXT-X-STREAM-INF:BANDWIDTH=300000,RESOLUTION=320x180\n"
                            + "https://" + MEDIA + directory + "/original.m3u8\n").getBytes(StandardCharsets.UTF_8);
                } else if (path.endsWith("/original.m3u8") || path.endsWith("/low.m3u8")) {
                    if (path.startsWith("/" + BEST_FAIL + "/") && path.endsWith("/original.m3u8")) {
                        responseCode = HTTP_INTERNAL_ERROR;
                        body = new byte[0];
                        return;
                    }
                    body = ("#EXTM3U\n#EXT-X-VERSION:6\n#EXT-X-PLAYLIST-TYPE:VOD\n#EXT-X-TARGETDURATION:3\n"
                            + "#EXT-X-MAP:URI=\"media.mp4\",BYTERANGE=\"1272@0\"\n"
                            + "#EXTINF:2.0214,\n#EXT-X-BYTERANGE:" + (hlsVideo.length - 1272) + "@1272\n"
                            + "media.mp4\n#EXT-X-ENDLIST\n").getBytes(StandardCharsets.UTF_8);
                } else {
                    body = "/catch.mp4".equals(path) ? catchVideo : path.endsWith("/media.mp4") ? hlsVideo : video;
                    String range = getRequestProperty("Range");
                    if (range != null) {
                        String[] endpoints = range.substring("bytes=".length()).split("-");
                        int start = Integer.parseInt(endpoints[0]), end = Integer.parseInt(endpoints[1]) + 1;
                        if (start < 0 || end > body.length || start >= end) throw new IOException("Invalid test range");
                        body = Arrays.copyOfRange(body, start, end);
                        responseCode = HTTP_PARTIAL;
                    }
                }
                return;
            }
            if (cookie != null && cookie.contains("soop_vod_fixture=local")) apiSawTestCookie = true;
            Uri form = Uri.parse("https://localhost/?" + post.toString("UTF-8"));
            String id = form.getQueryParameter("nTitleNo");
            if (!"10".equals(form.getQueryParameter("nApiLevel"))) throw new IOException("Incorrect playback API level");
            requests.add("VIEW:" + id);
            String json;
            if (UNAVAILABLE.equals(id)) {
                json = "{\"result\":1,\"data\":{\"code\":-6205}}";
            } else {
                boolean ageVerified = cookie != null && cookie.contains("soop_age_fixture=verified");
                if (ageVerified) apiSawAgeCookie = true;
                String adult = DENIED.equals(id) && !ageVerified ? "notLogin" : "pass";
                String returnedId = MISMATCH.equals(id) ? ALLOWED : id;
                json = "{\"result\":1,\"data\":{\"title_no\":" + returnedId
                        + ",\"title\":\"테스트 VOD\",\"adult_status\":\"" + adult
                        + "\",\"grade\":" + (DENIED.equals(id) ? "19" : "0")
                        + ",\"file_resolution\":\"320x180\",\"files\":[" + part(id, 2) + "," + part(id, 1) + "]}}";
            }
            body = json.getBytes(StandardCharsets.UTF_8);
        }
        @Override public String getHeaderField(String name) { return "Location".equalsIgnoreCase(name) ? location : null; }
        @Override public int getResponseCode() throws IOException { connect(); return responseCode; }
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

    private static String part(String id, int order) {
        String base = "https://" + MEDIA + "/" + id + "/";
        boolean hls = HLS.equals(id) || BEST_FAIL.equals(id);
        String source = hls ? base + order + "/master.smil/manifest.m3u8" : base + order + ".mp4";
        String best = hls ? base + order + "/original.m3u8" : source;
        String lower = hls ? base + order + "/low.m3u8" : base + order + "-low.mp4";
        return "{\"file_order\":" + order + ",\"grade\":0,\"hide\":\"N\",\"duration\":2000,\"file\":\"" + source
                + "\",\"quality_info\":[{\"name\":\"original\",\"resolution\":\"320x180\",\"bitrate\":\"300k\","
                + "\"file\":\"" + best + "\"},{\"name\":\"sd\",\"resolution\":\"160x90\",\"bitrate\":\"100k\","
                + "\"file\":\"" + lower + "\"}]}";
    }
}
