package com.shaterguy.soopdownloader.engine;

import org.json.JSONObject;
import org.junit.Test;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class VodDownloadsTest {
    private static final String AUTH = "{\"RESULT\":1,\"DOWN\":\"1\"}";

    @Test public void distinguishesMissingPermissionFromDenialAndExpiredLogin() {
        for (String body : new String[]{"{}", "{DOWN:null}", "{DOWN:'unknown'}", "{DOWN:[1]}",
                "{DOWN:0.5}", "{RESULT:0,DOWN:1}", "{RESULT:-2,DOWN:0}"}) {
            IOException error = rejectedGrant(body);
            assertFalse(error instanceof Engine.VodPermissionException);
        }
        for (String body : new String[]{"{RESULT:1,DOWN:0}", "{DOWN:false}"}) {
            IOException error = rejectedGrant(body);
            assertTrue(error instanceof Engine.VodPermissionException);
            assertTrue(error.getMessage().contains("다운로드 권한이 없습니다"));
        }
        assertTrue(rejectedGrant("{RESULT:-1,MSG:'비로그인'}").getMessage().contains("로그인이 필요"));
        assertTrue(rejectedGrant("{RESULT:-7}").getMessage().contains("응답 코드 -7"));
    }

    private IOException rejectedGrant(String body) {
        return assertThrows(IOException.class, () -> VodDownloads.list("42", form -> {
            assertEquals("szWork=CHK&nTitleNo=42", form);
            return new JSONObject(body);
        }));
    }

    @Test public void sameFailureCodeReportsDifferentReasonsWithoutRequestingFiles() {
        IOException denied = rejectedGrant("{RESULT:-2,MSG:'다운로드 권한이 없습니다.',DOWN:1}");
        assertTrue(denied instanceof Engine.VodPermissionException);
        assertTrue(denied.getMessage().contains("다운로드 권한이 없습니다."));
        assertTrue(denied.getMessage().contains("응답 코드 -2"));
        assertTrue(rejectedGrant("{RESULT:-2,MSG:'비로그인'}") instanceof Engine.VodPermissionException);

        IOException unavailable = rejectedGrant("{RESULT:-2,MSG:'영상 정보를 찾을 수 없습니다.'}");
        assertFalse(unavailable instanceof Engine.VodPermissionException);
        assertTrue(unavailable.getMessage().contains("영상 정보를 찾을 수 없습니다."));
        assertTrue(unavailable.getMessage().contains("PC의 SOOP 플레이어"));
        assertTrue(rejectedGrant("{RESULT:-2,MSG:'권한이 없습니다.'}") instanceof Engine.VodPermissionException);
        IOException link = rejectedGrant("{RESULT:-2,MSG:'영상 확인 필요<br>https://example.test/private'}");
        assertTrue(link.getMessage().contains("영상 확인 필요"));
        assertFalse(link.getMessage().contains("private"));
        for (String body : new String[]{"{RESULT:-2}", "{RESULT:-2,MSG:null}",
                "{RESULT:-2,MSG:{id:'private'}}", "{RESULT:-2,MSG:'https://example.test/private'}"}) {
            IOException ambiguous = rejectedGrant(body);
            assertFalse(ambiguous instanceof Engine.VodPermissionException);
            assertTrue(ambiguous.getMessage().contains("PC의 SOOP 플레이어"));
            assertFalse(ambiguous.getMessage().contains("private"));
        }
    }

    @Test public void acceptsTheOfficialPlayersNumericGrantAcrossJsonTypes() throws Exception {
        for (String grant : new String[]{"1", "'1'", "'1.0'", "true"}) {
            List<VodDownloads.Part> parts = VodDownloads.list("42", form -> {
                if (form.startsWith("szWork=CHK")) return new JSONObject("{DOWN:" + grant + "}");
                return new JSONObject("{FILE_LIST:[{file_order:1,file_name:'item',file_low:[{name:'original'}]}]}");
            });
            assertEquals(1, parts.size());
        }
    }

    @Test public void aPlaybackFileOrAnErrorDoesNotGrantDownloadPermission() {
        for (String body : new String[]{"{}", "{\"files\":[{}]}", "{\"RESULT\":1,\"DOWN\":0}",
                "{\"RESULT\":0,\"DOWN\":1}", "{\"RESULT\":-2,\"DOWN\":1}", "{\"RESULT\":-1}"}) {
            AtomicInteger calls = new AtomicInteger();
            assertThrows(IOException.class, () -> VodDownloads.list("42", form -> {
                assertEquals("szWork=CHK&nTitleNo=42", form);
                calls.incrementAndGet();
                return new JSONObject(body);
            }));
            assertEquals(1, calls.get());
        }
    }

    @Test public void selectsOfferedLevelsAndEncodesTheExactOrderedFile() throws Exception {
        String files = "{FILE_LIST:[{file_order:2,file_name:'B + &.mp4',file_duration:'00:01:35',"
                + "file_low:[{name:'sd',label:'360p'},{name:'hd',label:'1080p'}]},"
                + "{file_order:1,file_name:'first',file_low:[{name:'hd',label:'720p'},{name:'original'}]}]}";
        List<VodDownloads.Part> parts = list(files);
        assertEquals(2, parts.size());
        assertEquals("original", parts.get(0).quality);
        assertEquals(2, parts.get(1).order);
        assertEquals("hd", parts.get(1).quality);
        assertEquals(95000, parts.get(1).durationMs);
        String url = "https://media.sooplive.com/one?token=fixture";
        assertEquals(url, VodDownloads.mediaUrl("42", parts.get(1), form -> {
            assertEquals("szWork=DOWN_URL&nTitleNo=42&nFileOrder=2&szFileLevel=hd&szFileName=B+%2B+%26.mp4&clipFrom=&clipTo=", form);
            return new JSONObject().put("DOWN_URL", url);
        }));
        for (String reply : new String[]{"{}", "{RESULT:-1,DOWN_URL:'https://vod.sooplive.com/file'}",
                "{DOWN_URL:'https://vod.sooplive.com.evil.test/private'}"}) {
            assertThrows(IOException.class, () -> VodDownloads.mediaUrl("42", parts.get(0),
                    form -> new JSONObject(reply)));
        }
    }

    @Test public void refusesEmptyDuplicateAndUnusableParts() {
        String part = "{file_order:1,file_name:'first',file_low:[{name:'original'}]}";
        for (String files : new String[]{"{FILE_LIST:[]}", "{FILE_LIST:[" + part + "," + part + "]}",
                "{FILE_LIST:[{file_order:1,file_name:'empty',file_low:[]}]}"}) {
            assertThrows(IOException.class, () -> list(files));
        }
    }

    @Test public void equalResolutionUsesFpsThenBitrateWithoutRequestingLowerFiles() throws Exception {
        String files = "{FILE_LIST:[{file_order:1,file_name:'item',file_low:["
                + "{name:'original',resolution:'1920x1080',fps:30,bitrate:'8000k'},"
                + "{name:'middle',resolution:'1920x1080',fps:60,bitrate:'4000k'},"
                + "{name:'best',resolution:'1920x1080',fps:60,bitrate:'6000k'}]}]}";
        VodDownloads.Part part = list(files).get(0);
        assertEquals("best", part.quality);
        assertEquals("https://vod.sooplive.com/file.mp4", VodDownloads.mediaUrl("42", part,
                form -> new JSONObject().put("DOWN_URL", "/file.mp4")));
    }

    private static List<VodDownloads.Part> list(String files) throws Exception {
        return VodDownloads.list("42", form -> {
            if (form.startsWith("szWork=CHK")) return new JSONObject(AUTH);
            assertEquals("szWork=LIST&nTitleNo=42&nSkipAdult=0", form);
            return new JSONObject(files);
        });
    }
}
