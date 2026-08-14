package com.removewatermark.service;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.removewatermark.dto.ParseResult;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Service
public class VideoParseService {

    private static final String MOBILE_UA =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 16_6 like Mac OS X) AppleWebKit/605.1.15 "
                    + "(KHTML, like Gecko) Version/16.6 Mobile/15E148 Safari/604.1";

    public ParseResult parseVideo(String txt) {
        try {
            String url = extractUrl(txt);
            if (url == null) {
                return null;
            }

            String redirectUrl = resolveFinalUrl(url);
            if (redirectUrl == null) {
                redirectUrl = url;
            }
            // 图文 slides 分享页无 _ROUTER_DATA，需改写为 video/note 分享页
            redirectUrl = normalizeDouyinShareUrl(redirectUrl);

            Document document = Jsoup.connect(redirectUrl)
                    .userAgent(MOBILE_UA)
                    .timeout(20000)
                    .get();

            JSONObject respJson = new JSONObject();
            Elements scriptElements = document.select("script");
            for (Element scriptElement : scriptElements) {
                String scriptContent = scriptElement.html();
                if (scriptContent.contains("window._ROUTER_DATA")) {
                    parseRouterData(scriptContent, respJson);
                } else if (scriptContent.contains("window.__INITIAL_STATE__")) {
                    parseInitialState(scriptContent, respJson);
                } else if (scriptContent.contains("window.INIT_STATE")) {
                    parseInitState(scriptContent, respJson);
                }
            }

            if (respJson.isEmpty()) {
                return null;
            }
            return toParseResult(respJson);
        } catch (Exception e) {
            log.error("解析失败", e);
            return null;
        }
    }

    private ParseResult toParseResult(JSONObject json) {
        ParseResult result = new ParseResult();
        result.setTitle(json.getString("title"));
        result.setNickName(json.getString("nickName"));
        result.setType(json.getInteger("type"));
        result.setVideoUrl(json.getString("videoUrl"));
        if (json.containsKey("imageList")) {
            JSONArray arr = json.getJSONArray("imageList");
            List<String> images = new ArrayList<>();
            for (int i = 0; i < arr.size(); i++) {
                images.add(arr.getString(i));
            }
            result.setImageList(images);
        }
        return result;
    }

    private String extractUrl(String msg) {
        Matcher matcher = Pattern.compile("(https?://[\\w./?%&=#~+:\\-]+)").matcher(msg);
        if (!matcher.find()) {
            return null;
        }
        String url = matcher.group(1);
        // 去掉粘贴时粘在链接尾部的中文/标点
        while (url.length() > 0 && !Character.isLetterOrDigit(url.charAt(url.length() - 1))
                && url.charAt(url.length() - 1) != '/') {
            url = url.substring(0, url.length() - 1);
        }
        return url;
    }

    /**
     * 抖音图文短链常跳到 /share/slides/{id}，该页是前端渲染壳，没有嵌入作品数据。
     * 改写为 /share/video/{id}/ 或保留已是 video/note 的地址。
     */
    private String normalizeDouyinShareUrl(String url) {
        if (!StringUtils.hasText(url)) {
            return url;
        }
        Matcher slides = Pattern.compile(
                "(?i)https?://(?:www\\.)?(?:iesdouyin|douyin)\\.com/share/slides/(\\d+)"
        ).matcher(url);
        if (slides.find()) {
            return "https://www.iesdouyin.com/share/video/" + slides.group(1) + "/";
        }
        // 短链解析后偶发带 query 的 slides，上面已覆盖；再兜底从 URL 中抽 aweme id
        if (url.contains("/share/slides/")) {
            Matcher idMatcher = Pattern.compile("/share/slides/(\\d+)").matcher(url);
            if (idMatcher.find()) {
                return "https://www.iesdouyin.com/share/video/" + idMatcher.group(1) + "/";
            }
        }
        return url;
    }

    /** 跟随短链重定向（最多若干跳），得到最终落地页 */
    private String resolveFinalUrl(String startUrl) {
        String current = startUrl;
        for (int i = 0; i < 5; i++) {
            String next = getRedirectUrl(current);
            if (next == null) {
                return current;
            }
            if (next.startsWith("/")) {
                try {
                    URL base = new URL(current);
                    next = new URL(base, next).toString();
                } catch (Exception e) {
                    return current;
                }
            }
            current = next;
        }
        return current;
    }

    private void parseRouterData(String scriptContent, JSONObject respJson) {
        String jsonData = extractJsonData(scriptContent);
        JSONObject jsonObject = JSONObject.parseObject(jsonData);
        JSONObject loaderDataJson = jsonObject.getJSONObject("loaderData");
        if (loaderDataJson != null) {
            parsePageInfo(loaderDataJson, respJson);
        }
    }

    private void parsePageInfo(JSONObject loaderDataJson, JSONObject respJson) {
        JSONObject pageInfoJson = loaderDataJson.getJSONObject("video_(id)/page");
        JSONObject notePageInfoJson = loaderDataJson.getJSONObject("note_(id)/page");

        if (pageInfoJson != null) {
            parseVideoInfo(pageInfoJson, respJson);
        } else if (notePageInfoJson != null) {
            parseNoteInfo(notePageInfoJson, respJson);
        }
    }

    private void parseVideoInfo(JSONObject pageInfoJson, JSONObject respJson) {
        JSONObject videoInfoRes = pageInfoJson.getJSONObject("videoInfoRes");
        if (videoInfoRes != null) {
            JSONObject itemList = videoInfoRes.getJSONArray("item_list").getJSONObject(0);
            // 抖音图集也会走 video_(id)/page，需根据 aweme_type / images 区分
            if (isDouyinImagePost(itemList)) {
                populateDouyinImageResponse(itemList, respJson);
            } else {
                populateVideoResponse(itemList, respJson);
            }
        }
    }

    /**
     * aweme_type: 2/68 等为图集；有 images 数组也视为图集。
     * 图集的 play_addr 往往是背景音乐 mp3，不能当视频。
     */
    private boolean isDouyinImagePost(JSONObject itemList) {
        JSONArray images = itemList.getJSONArray("images");
        if (images != null && !images.isEmpty()) {
            return true;
        }
        Integer awemeType = itemList.getInteger("aweme_type");
        return awemeType != null && (awemeType == 2 || awemeType == 68 || awemeType == 150);
    }

    private void populateDouyinImageResponse(JSONObject itemList, JSONObject respJson) {
        String desc = itemList.getString("desc");
        String nickName = itemList.getJSONObject("author").getString("nickname");
        JSONArray jsonArray = itemList.getJSONArray("images");
        ArrayList<String> imageList = new ArrayList<>();
        if (jsonArray != null) {
            for (Object object : jsonArray) {
                JSONObject imageJson = JSONObject.parseObject(object.toString());
                String url = pickDouyinImageUrl(imageJson);
                if (StringUtils.hasText(url)) {
                    imageList.add(url);
                }
            }
        }
        respJson.put("title", desc);
        respJson.put("nickName", nickName);
        respJson.put("type", 2);
        respJson.put("imageList", imageList);
    }

    /** 优先无水印 url_list 中的 jpeg（体积约为 webp 的 3 倍，观感更清晰） */
    private String pickDouyinImageUrl(JSONObject imageJson) {
        String fromUrlList = pickBestFromUrlList(imageJson.getJSONArray("url_list"));
        if (StringUtils.hasText(fromUrlList)) {
            return fromUrlList;
        }
        return pickBestFromUrlList(imageJson.getJSONArray("download_url_list"));
    }

    private String pickBestFromUrlList(JSONArray urlList) {
        if (urlList == null || urlList.isEmpty()) {
            return null;
        }
        String fallback = null;
        for (int i = 0; i < urlList.size(); i++) {
            String url = normalizeUrl(urlList.getString(i));
            if (!StringUtils.hasText(url)) {
                continue;
            }
            String lower = url.toLowerCase();
            // 跳过带显式水印模板的地址
            if (lower.contains("-water:") || lower.contains("tplv-dy-lqen-new-water")) {
                continue;
            }
            if (fallback == null) {
                fallback = url;
            }
            if (lower.contains(".jpeg") || lower.contains(".jpg")) {
                return url;
            }
        }
        return fallback;
    }

    private void populateVideoResponse(JSONObject itemList, JSONObject respJson) {
        String desc = itemList.getString("desc");
        String nickName = itemList.getJSONObject("author").getString("nickname");
        String videoUrl = itemList.getJSONObject("video").getJSONObject("play_addr")
                .getJSONArray("url_list").get(0).toString()
                .replace("playwm", "play")
                .replace("720p", "1080p");

        respJson.put("title", desc);
        respJson.put("nickName", nickName);
        respJson.put("type", 1);
        respJson.put("videoUrl", videoUrl);
    }

    private void parseNoteInfo(JSONObject notePageInfoJson, JSONObject respJson) {
        JSONObject videoInfoRes = notePageInfoJson.getJSONObject("videoInfoRes");
        JSONObject itemList = videoInfoRes.getJSONArray("item_list").getJSONObject(0);
        populateDouyinImageResponse(itemList, respJson);
    }

    private void parseInitialState(String scriptContent, JSONObject respJson) {
        String jsonData = extractJsonData(scriptContent).replaceAll("undefined", "\"undefined\"");
        JSONObject jsonObject = JSONObject.parseObject(jsonData);
        JSONObject noteData = jsonObject.getJSONObject("noteData");
        JSONObject data = noteData.getJSONObject("data");
        JSONObject noteDataJson = data.getJSONObject("noteData");
        String desc = noteDataJson.getString("desc");
        String type = noteDataJson.getString("type");
        String nickName = noteDataJson.getJSONObject("user").getString("nickName");

        if ("video".equals(type)) {
            String videoUrl = noteDataJson.getJSONObject("video").getJSONObject("media")
                    .getJSONObject("stream").getJSONArray("h265").getJSONObject(0)
                    .getString("masterUrl");
            respJson.put("title", desc);
            respJson.put("nickName", nickName);
            respJson.put("type", 1);
            respJson.put("videoUrl", videoUrl);
        } else {
            JSONArray jsonArray = noteDataJson.getJSONArray("imageList");
            ArrayList<String> imageList = new ArrayList<>();
            parseXhsImageList(jsonArray, imageList);
            respJson.put("title", desc);
            respJson.put("nickName", nickName);
            respJson.put("type", 2);
            respJson.put("imageList", imageList);
        }
    }

    private void parseXhsImageList(JSONArray jsonArray, ArrayList<String> imageList) {
        for (Object object : jsonArray) {
            JSONObject imageJson = JSONObject.parseObject(object.toString());
            JSONObject stream = imageJson.getJSONObject("stream");
            String url = null;
            if (stream != null && !stream.isEmpty()) {
                url = stream.getJSONArray("h264").getJSONObject(0).getString("masterUrl");
            }
            if (!StringUtils.hasText(url)) {
                url = buildXhsImageUrl(imageJson);
            }
            if (StringUtils.hasText(url)) {
                imageList.add(url);
            }
        }
    }

    /**
     * 小红书无水印原图：优先用 traceId/fileId 走 ci.xiaohongshu.com，
     * 避免 sns-webpic 带签名路径过期导致 403。
     */
    private String buildXhsImageUrl(JSONObject imageJson) {
        String fileId = firstNonBlank(
                imageJson.getString("traceId"),
                imageJson.getString("fileId"),
                extractXhsFileId(imageJson.getString("urlDefault")),
                extractXhsFileId(imageJson.getString("url"))
        );
        if (StringUtils.hasText(fileId)) {
            // 不带 imageView2 宽高限制，返回无水印原图
            return "https://ci.xiaohongshu.com/" + fileId;
        }
        String urlDefault = imageJson.getString("urlDefault");
        if (StringUtils.hasText(urlDefault)) {
            return normalizeUrl(urlDefault);
        }
        String url = imageJson.getString("url");
        return StringUtils.hasText(url) ? normalizeUrl(url) : null;
    }

    private String extractXhsFileId(String url) {
        if (!StringUtils.hasText(url)) {
            return null;
        }
        // .../1040g2sg....!h5_1080jpg 或 .../1040g2sg....
        Matcher matcher = Pattern.compile("/(1040[a-zA-Z0-9]+)(?:!|\\?|$)").matcher(url);
        return matcher.find() ? matcher.group(1) : null;
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (StringUtils.hasText(value)) {
                return value;
            }
        }
        return null;
    }

    private String normalizeUrl(String url) {
        if (url.startsWith("//")) {
            return "https:" + url;
        }
        if (url.startsWith("http://")) {
            return "https://" + url.substring(7);
        }
        return url;
    }

    private void parseInitState(String scriptContent, JSONObject respJson) {
        String jsonData = extractJsonData(scriptContent);
        JSONObject jsonObject = JSONObject.parseObject(jsonData);
        String prefix = "tusjoh.0sftu0xe0vhI6Bqq0qipup0tjnqmf0jogp@lqo";
        JSONObject object = findJSONObjectByPrefix(jsonObject, prefix);
        if (object != null) {
            JSONObject photo = object.getJSONObject("photo");
            String userName = photo.getString("userName");
            String caption = photo.getString("caption");
            JSONArray jsonArray = photo.getJSONArray("mainMvUrls");

            if (!jsonArray.isEmpty()) {
                String videoUrl = jsonArray.getJSONObject(0).getString("url");
                respJson.put("title", caption);
                respJson.put("nickName", userName);
                respJson.put("type", 1);
                respJson.put("videoUrl", videoUrl);
            } else {
                parseAtlasPhoto(photo, respJson, caption, userName);
            }
        }
    }

    private void parseAtlasPhoto(JSONObject photo, JSONObject respJson, String caption, String userName) {
        JSONObject atlasJson = photo.getJSONObject("ext_params").getJSONObject("atlas");
        String http = atlasJson.getJSONArray("cdn").get(0).toString();
        JSONArray atlasJsonJSONArray = atlasJson.getJSONArray("list");
        ArrayList<String> imageList = new ArrayList<>();
        for (Object o : atlasJsonJSONArray) {
            String imagUrl = "https://" + http + o;
            imageList.add(imagUrl);
        }
        respJson.put("title", caption);
        respJson.put("nickName", userName);
        respJson.put("type", 2);
        respJson.put("imageList", imageList);
    }

    private String extractJsonData(String scriptContent) {
        return scriptContent.substring(scriptContent.indexOf("{"), scriptContent.lastIndexOf("}") + 1);
    }

    private static JSONObject findJSONObjectByPrefix(JSONObject jsonObject, String prefix) {
        for (Map.Entry<String, Object> entry : jsonObject.entrySet()) {
            if (entry.getKey().startsWith(prefix)) {
                return (JSONObject) entry.getValue();
            }
        }
        return null;
    }

    public String getRedirectUrl(String redirectUrl) {
        HttpURLConnection connection = null;
        try {
            URL url = new URL(redirectUrl);
            connection = (HttpURLConnection) url.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(10000);
            connection.setRequestProperty("User-Agent", MOBILE_UA);
            int responseCode = connection.getResponseCode();
            if (responseCode == HttpURLConnection.HTTP_MOVED_TEMP
                    || responseCode == HttpURLConnection.HTTP_MOVED_PERM
                    || responseCode == HttpURLConnection.HTTP_SEE_OTHER
                    || responseCode == 307
                    || responseCode == 308) {
                return connection.getHeaderField("Location");
            }
        } catch (IOException e) {
            log.error("获取重定向失败", e);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
        return null;
    }
}
