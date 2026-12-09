package com.shaterguy.soopdownloader.engine;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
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
        if (auth.optInt("RESULT") == -1) {
            throw new Engine.VodPermissionException("앱의 ‘SOOP 계정’에서 다운로드 권한이 있는 계정으로 로그인한 뒤 다시 시도해 주세요.");
        }
        if (failed(auth) || !"1".equals(auth.optString("DOWN"))) {
            throw new Engine.VodPermissionException("SOOP에서 이 VOD의 다운로드를 허용하지 않았습니다.");
        }

        JSONObject response = api.post("szWork=LIST&nTitleNo=" + id + "&nSkipAdult=0");
        JSONArray files = response.optJSONArray("FILE_LIST");
        if (failed(response) || files == null || files.length() == 0) {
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
        String url = response.optString("DOWN_URL");
        if (failed(response) || url.isEmpty()) {
            throw new IOException("SOOP에서 선택한 원본 파일의 다운로드 주소를 발급하지 않았습니다.");
        }
        if (url.startsWith("/")) url = URI.create(ENDPOINT).resolve(url).toString();
        return MediaPlan.trusted(url).toString();
    }

    private static boolean failed(JSONObject reply) {
        return reply.has("RESULT") && !"1".equals(reply.optString("RESULT"));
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
