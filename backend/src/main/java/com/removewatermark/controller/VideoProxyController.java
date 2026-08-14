package com.removewatermark.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.util.List;

@Slf4j
@RestController
@RequestMapping("/api")
public class VideoProxyController {

    private static final String MOBILE_UA =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 16_6 like Mac OS X) AppleWebKit/605.1.15 "
                    + "(KHTML, like Gecko) Version/16.6 Mobile/15E148 Safari/604.1";

    private static final List<String> ALLOWED_HOST_PARTS = List.of(
            "douyinvod.com",
            "douyin.com",
            "douyinpic.com",
            "iesdouyin.com",
            "snssdk.com",
            "byteimg.com",
            "ibyteimg.com",
            "pstatp.com",
            "byteicdn.com",
            "tiktokcdn.com",
            "xhscdn.com",
            "xiaohongshu.com"
    );

    @GetMapping("/proxy/video")
    public void proxyVideo(
            @RequestParam String url,
            @RequestParam(required = false, defaultValue = "false") boolean download,
            @RequestParam(required = false) String filename,
            HttpServletRequest request,
            HttpServletResponse response) {
        if (!StringUtils.hasText(url) || !isAllowedHost(url)) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }

        HttpURLConnection connection = null;
        try {
            String target = normalizeUrl(url);
            String range = request.getHeader("Range");
            connection = openConnection(target, range);

            int code = connection.getResponseCode();
            if (isRedirect(code)) {
                String location = connection.getHeaderField("Location");
                connection.disconnect();
                if (!StringUtils.hasText(location) || !isAllowedHost(location)) {
                    response.setStatus(code);
                    return;
                }
                connection = openConnection(normalizeUrl(location), range);
                code = connection.getResponseCode();
            }

            if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
                log.warn("视频代理上游返回 {}: {}", code, target);
                response.setStatus(code);
                return;
            }

            String contentType = connection.getContentType();
            if (!StringUtils.hasText(contentType) || contentType.contains("text/html")) {
                contentType = "video/mp4";
            }

            response.setStatus(code);
            response.setHeader("Content-Type", contentType);
            response.setHeader("Accept-Ranges", "bytes");
            response.setHeader("Cache-Control", "public, max-age=3600");
            response.setHeader("Access-Control-Expose-Headers", "Content-Length,Content-Range,Accept-Ranges");

            String contentLength = connection.getHeaderField("Content-Length");
            if (StringUtils.hasText(contentLength)) {
                response.setHeader("Content-Length", contentLength);
            }
            String contentRange = connection.getHeaderField("Content-Range");
            if (StringUtils.hasText(contentRange)) {
                response.setHeader("Content-Range", contentRange);
            }

            if (download) {
                String name = StringUtils.hasText(filename) ? filename : "video.mp4";
                response.setHeader("Content-Disposition",
                        "attachment; filename=\"" + name.replace("\"", "") + "\"");
            }

            try (InputStream in = connection.getInputStream();
                 OutputStream out = response.getOutputStream()) {
                in.transferTo(out);
                out.flush();
            }
        } catch (Exception e) {
            log.error("视频代理失败: {}", url, e);
            if (!response.isCommitted()) {
                response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
            }
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private HttpURLConnection openConnection(String target, String range) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(target).openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("User-Agent", MOBILE_UA);
        connection.setRequestProperty("Referer", resolveReferer(target));
        connection.setRequestProperty("Origin", resolveOrigin(target));
        connection.setRequestProperty("Accept", "*/*");
        if (StringUtils.hasText(range)) {
            connection.setRequestProperty("Range", range);
        }
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(120000);
        return connection;
    }

    private String resolveReferer(String target) {
        String host = URI.create(target).getHost();
        if (host != null && (host.contains("xiaohongshu") || host.contains("xhscdn"))) {
            return "https://www.xiaohongshu.com/";
        }
        return "https://www.douyin.com/";
    }

    private String resolveOrigin(String target) {
        String host = URI.create(target).getHost();
        if (host != null && (host.contains("xiaohongshu") || host.contains("xhscdn"))) {
            return "https://www.xiaohongshu.com";
        }
        return "https://www.douyin.com";
    }

    private boolean isRedirect(int code) {
        return code == HttpURLConnection.HTTP_MOVED_TEMP
                || code == HttpURLConnection.HTTP_MOVED_PERM
                || code == HttpURLConnection.HTTP_SEE_OTHER
                || code == 307
                || code == 308;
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

    private boolean isAllowedHost(String url) {
        try {
            String host = URI.create(url.startsWith("//") ? "https:" + url : url).getHost();
            if (host == null) {
                return false;
            }
            String lower = host.toLowerCase();
            for (String part : ALLOWED_HOST_PARTS) {
                if (lower.contains(part)) {
                    return true;
                }
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }
}
