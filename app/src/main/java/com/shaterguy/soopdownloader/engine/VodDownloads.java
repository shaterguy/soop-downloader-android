package com.shaterguy.soopdownloader.engine;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The CHK, LIST and DOWN_URL operations used by the official VOD download menu. */
final class VodDownloads {
    static final String ENDPOINT = "https://vod.sooplive.com/api/chk_download_auth.php";
    private static final Pattern HEIGHT = Pattern.compile("(\\d{3,4})p", Pattern.CASE_INSENSITIVE);
    private static final String CHECK_PERMISSION = "권한 확인";
    private static final String CHECK_PC_MENU =
            "같은 계정으로 PC의 SOOP 플레이어에서 이 영상의 더보기(⋯)에 다운로드가 있는지 확인해 주세요.";

    interface Api {
        JSONObject post(String form) throws Exception;
    }

    static final class Part {
        final int order;
        final String fileName, title, quality;
        final long durationMs;

        Part(int order, String fileName, String title, String quality, long durationMs) {
            this.order = order;
            this.fileName = fileName;
            this.title = title;
            this.quality = quality;
            this.durationMs = durationMs;
        }
    }

    private VodDownloads() {}

    static List<Part> list(String id, Api api) throws Exception {
        JSONObject auth = api.post("szWork=CHK&nTitleNo=" + id);
        checkResult(auth, CHECK_PERMISSION);
        Object down = auth.opt("DOWN");
        if (Boolean.FALSE.equals(down) || numericValue(down, 0))
            throw new Engine.VodPermissionException("현재 계정에는 이 VOD의 다운로드 권한이 없습니다. 방송자에게 권한을 요청하거나 권한이 있는 계정으로 로그인해 주세요.");
        if (!(Boolean.TRUE.equals(down) || numericValue(down, 1)))
            throw new IOException("SOOP 권한 응답에서 다운로드 허용 여부를 확인할 수 없습니다. 잠시 후 다시 시도해 주세요.");

        JSONObject response = api.post("szWork=LIST&nTitleNo=" + id + "&nSkipAdult=0");
        checkResult(response, "파일 목록 조회");
        JSONArray files = response.optJSONArray("FILE_LIST");
        if (files == null || files.length() == 0) {
            throw new IOException("SOOP에서 다운로드할 VOD 파일을 제공하지 않았습니다.");
        }
        TreeMap<Integer, Part> parts = new TreeMap<>();
        for (int i = 0; i < files.length(); i++) {
            JSONObject file = files.getJSONObject(i);
            int order = file.getInt("file_order");
            String name = file.getString("file_name");
            if (order < 0 || name.isEmpty() || file.isNull("file_name") || parts.containsKey(order)) {
                throw new IOException("VOD 다운로드 구간 정보를 확인할 수 없습니다.");
            }
            String title = file.optString("print_file_name", "SOOP VOD " + id);
            String quality = highestQuality(file.getJSONArray("file_low"));
            parts.put(order, new Part(order, name, title, quality, durationMs(file.optString("file_duration"))));
        }
        return new ArrayList<>(parts.values());
    }

    static String mediaUrl(String id, Part part, Api api) throws Exception {
        String form = "szWork=DOWN_URL&nTitleNo=" + id + "&nFileOrder=" + part.order
                + "&szFileLevel=" + URLEncoder.encode(part.quality, "UTF-8")
                + "&szFileName=" + URLEncoder.encode(part.fileName, "UTF-8") + "&clipFrom=&clipTo=";
        JSONObject response = api.post(form);
        checkResult(response, "다운로드 주소 발급");
        String url = response.optString("DOWN_URL");
        if (response.isNull("DOWN_URL") || url.isEmpty()) {
            throw new IOException("SOOP에서 선택한 원본 파일의 다운로드 주소를 발급하지 않았습니다.");
        }
        if (url.startsWith("/")) url = URI.create(ENDPOINT).resolve(url).toString();
        return MediaPlan.trusted(url).toString();
    }

    private static boolean numericValue(Object value, int expected) {
        if (!(value instanceof Number || value instanceof String)) return false;
        try {
            return new BigDecimal(value.toString().trim()).compareTo(BigDecimal.valueOf(expected)) == 0;
        } catch (NumberFormatException invalid) {
            return false;
        }
    }

    private static void checkResult(JSONObject reply, String stage) throws IOException {
        Object result = reply.opt("RESULT");
        if (!reply.has("RESULT") || numericValue(result, 1)) return;
        String code = String.valueOf(result);
        String heading = "SOOP " + stage + " 실패"
                + (code.matches("-?[0-9]{1,9}") ? " (응답 코드 " + code + ")" : "");
        String reason = serverReason(reply.opt("MSG"));
        String detail = reason.isEmpty() ? heading : heading + "\n" + reason;
        if (reason.matches("(비로그인|로그인이 필요합니다|로그인 후 이용해 주세요)[.!]?")
                || (numericValue(result, -1) && CHECK_PERMISSION.equals(stage) && !reply.has("MSG"))) {
            throw new Engine.VodPermissionException(detail + "\nSOOP 로그인이 필요합니다. 다운로드 권한이 있는 계정으로 로그인해 주세요.");
        }
        if (reason.matches(".*다운로드\\s*권한이?\\s*(없습니다|없는 (사용자|계정)입니다)[.!]?")
                || (CHECK_PERMISSION.equals(stage) && reason.matches("권한이 없습니다[.!]?"))) {
            throw new Engine.VodPermissionException(detail + "\n방송자에게 다운로드 권한을 요청하거나 권한이 있는 계정으로 로그인해 주세요.");
        }
        if (CHECK_PERMISSION.equals(stage)) detail += "\n" + CHECK_PC_MENU;
        throw new IOException(detail);
    }

    // MSG is server-controlled. Only display short prose, never the response body or a signed URL.
    private static String serverReason(Object value) {
        if (!(value instanceof String)) return "";
        String text = ((String) value).trim();
        if (text.length() > 400) return "";
        text = text.replaceAll("(?i)<br\\s*/?>", " ")
                .replaceAll("(?i)(?:https?://|www\\.)\\S+", "").replaceAll("\\s+", " ").trim();
        if (!text.matches("[\\p{L}\\p{M}\\p{N} ,.!?…·:()/'’‘“”\\[\\]\\-]+")
                || text.matches("(?i).*\\b(?:bearer|cookie|token|password)\\b.*")
                || text.matches(".*[A-Za-z0-9_\\-]{24,}.*")) return "";
        return text;
    }

    private static String highestQuality(JSONArray levels) throws Exception {
        List<MediaPlan.Variant> offered = new ArrayList<>();
        for (int i = 0; i < levels.length(); i++) {
            JSONObject level = levels.getJSONObject(i);
            String name = level.getString("name");
            if (name.isEmpty() || level.isNull("name")) throw new IOException("VOD 화질 정보가 비어 있습니다.");
            boolean original = "original".equalsIgnoreCase(name);
            int[] size = MediaPlan.resolution(level.optString("resolution"));
            if (size[1] == 0) {
                Matcher label = HEIGHT.matcher(level.optString("label"));
                if (label.find()) {
                    size[1] = Integer.parseInt(label.group(1));
                    size[0] = Math.round(size[1] * 16f / 9);
                } else if (original) {
                    // SOOP can label the source only as "원본" without giving dimensions.
                    return name;
                }
            }
            String rate = level.optString("bitrate", "0");
            boolean kilobits = rate.endsWith("k") || rate.endsWith("K");
            double bitrate = MediaPlan.decimal(kilobits ? rate.substring(0, rate.length()-1) : rate);
            MediaPlan.Variant candidate = new MediaPlan.Variant(name, size[0], size[1],
                    level.optDouble("fps", 0), (long)(kilobits ? bitrate * 1000 : bitrate));
            candidate.preference = original ? 1 : 0;
            offered.add(candidate);
        }
        // Equal or unlabelled levels retain the order offered in the download menu.
        return MediaPlan.best(offered).url;
    }

    private static long durationMs(String time) {
        if (!time.matches("\\d{1,3}:[0-5]\\d:[0-5]\\d")) return 0;
        String[] fields = time.split(":");
        return (Long.parseLong(fields[0]) * 3600 + Long.parseLong(fields[1]) * 60
                + Long.parseLong(fields[2])) * 1000;
    }
}
