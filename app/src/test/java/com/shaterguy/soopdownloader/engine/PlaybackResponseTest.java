package com.shaterguy.soopdownloader.engine;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.*;

public class PlaybackResponseTest {
    private static MediaPlan.Input input(String id, boolean catchVideo) throws IOException {
        return MediaPlan.parseInput("https://vod.sooplive.com/player/" + id + (catchVideo ? "/catch" : ""));
    }

    @Test public void acceptsAnOfferedVodStreamWithoutAnOfficialDownloadGrant() throws Exception {
        JSONObject video = new JSONObject().put("title_no", 42).put("adult_status", "pass")
                .put("DOWN", false).put("sub_upload_type", "subscriber").put("is_paid", true)
                .put("files", new JSONArray().put(new JSONObject().put("file", "https://media.sooplive.com/original.m3u8")));
        JSONObject response = new JSONObject().put("result", 1).put("data", video);
        assertSame(video, Engine.exactVideo(response, input("42", false)));
    }

    @Test public void ageRestrictionBlocksEvenReturnedAllAgesParts() throws Exception {
        String body;
        try (java.io.InputStream source = getClass().getResourceAsStream("/engine/age-gated-api.json")) {
            assertNotNull(source);
            body = new String(source.readAllBytes(), StandardCharsets.UTF_8);
        }
        JSONObject response = new JSONObject(body);
        JSONObject data = response.getJSONObject("data");
        assertEquals("notLogin", data.getString("adult_status"));
        assertEquals(2, data.getJSONArray("files").length());
        assertEquals(0, data.getJSONArray("files").getJSONObject(0).getInt("grade"));
        IOException error = assertThrows(Engine.LoginRequiredException.class,
                () -> Engine.exactVideo(response, input("213598209", false)));
        assertTrue(error.getMessage().contains("로그인"));
        data.put("adult_status", "pass");
        assertSame(data, Engine.exactVideo(response, input("213598209", false)));
    }

    @Test public void matchesExactCatchInsteadOfRecommendationAndChecksItsAgeStatus() throws Exception {
        JSONObject first = new JSONObject().put("title_no", 10).put("adult_status", "pass");
        JSONObject requested = new JSONObject().put("title_no", 42).put("adult_status", "notLogin");
        JSONObject response = new JSONObject().put("result", 1).put("data", new JSONArray().put(first).put(requested));
        assertThrows(Engine.LoginRequiredException.class, () -> Engine.exactVideo(response, input("42", true)));
        requested.put("adult_status", "pass");
        assertSame(requested, Engine.exactVideo(response, input("42", true)));
        assertThrows(IOException.class, () -> Engine.exactVideo(response, input("99", true)));
    }

    @Test public void rejectsMissingOrWrongVideoAndUnavailableResponses() throws Exception {
        for (String body : new String[]{"{}", "{result:0,data:{title_no:42}}", "{result:1,data:[]}",
                "{result:1,data:{title_no:99}}", "{result:1,data:{code:-6205}}",
                "{result:1,data:{code:-6221}}", "{result:1,data:{title_no:null}}"}) {
            assertThrows(IOException.class, () -> Engine.exactVideo(new JSONObject(body), input("42", false)));
        }
    }

    @Test public void onlyPlaybackApiUrlsReceiveTheirOwnCookieHeader() {
        for (String path : new String[]{"view", "catchview"})
            assertTrue(Engine.isPlaybackApi(URI.create("https://api.m.sooplive.com/station/video/a/" + path)));
        for (String url : new String[]{
                "https://vod-fixture.sooplive.com/video.mp4",
                "https://api.m.sooplive.com/station/video/a/view/extra",
                "https://api.m.sooplive.com.evil.test/station/video/a/view",
                "https://api.m.sooplive.com:444/station/video/a/view",
                "http://api.m.sooplive.com/station/video/a/view",
                "https://user@api.m.sooplive.com/station/video/a/view",
                "https://login.sooplive.com/afreeca/login.php",
                "https://vod.sooplive.com/api/chk_download_auth.php"}) {
            assertFalse(url, Engine.isPlaybackApi(URI.create(url)));
        }
    }
}
