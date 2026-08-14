package com.removewatermark.controller;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;

@Slf4j
@RestController
@RequestMapping("/api")
public class ImageProxyController {

    private static final String MOBILE_UA =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 16_6 like Mac OS X) AppleWebKit/605.1.15 "
                    + "(KHTML, like Gecko) Version/16.6 Mobile/15E148 Safari/604.1";

    @GetMapping("/proxy/image")
    public ResponseEntity<byte[]> proxyImage(
            @RequestParam String url,
            @RequestParam(required = false, defaultValue = "false") boolean download,
            @RequestParam(required = false) String filename) {
        if (!StringUtils.hasText(url) || !isAllowedHost(url)) {
            return ResponseEntity.badRequest().build();
        }
        HttpURLConnection connection = null;
        try {
            String target = normalizeImageUrl(url);
            connection = openConnection(target);

            int code = connection.getResponseCode();
            // follow one redirect manually (http -> https etc.)
            if (code == HttpURLConnection.HTTP_MOVED_TEMP
                    || code == HttpURLConnection.HTTP_MOVED_PERM
                    || code == HttpURLConnection.HTTP_SEE_OTHER
                    || code == 307 || code == 308) {
                String location = connection.getHeaderField("Location");
                connection.disconnect();
                if (!StringUtils.hasText(location) || !isAllowedHost(location)) {
                    return ResponseEntity.status(code).build();
                }
                connection = openConnection(normalizeImageUrl(location));
                code = connection.getResponseCode();
            }

            if (code != HttpURLConnection.HTTP_OK) {
                log.warn("图片代理上游返回 {}: {}", code, target);
                return ResponseEntity.status(code).build();
            }

            String contentType = connection.getContentType();
            if (!StringUtils.hasText(contentType) || contentType.contains("octet-stream")) {
                contentType = MediaType.IMAGE_JPEG_VALUE;
            }

            try (InputStream in = connection.getInputStream()) {
                byte[] data = in.readAllBytes();
                ResponseEntity.BodyBuilder builder = ResponseEntity.ok()
                        .header(HttpHeaders.CONTENT_TYPE, contentType)
                        .header(HttpHeaders.CACHE_CONTROL, "public, max-age=86400");
                if (download) {
                    String name = StringUtils.hasText(filename) ? filename : "image.jpg";
                    builder.header(HttpHeaders.CONTENT_DISPOSITION,
                            "attachment; filename=\"" + name.replace("\"", "") + "\"");
                }
                return builder.body(data);
            }
        } catch (Exception e) {
            log.error("图片代理失败: {}", url, e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private HttpURLConnection openConnection(String target) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(target).openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("User-Agent", MOBILE_UA);
        String referer = resolveReferer(target);
        connection.setRequestProperty("Referer", referer);
        connection.setRequestProperty("Origin", referer.replaceAll("/$", ""));
        connection.setRequestProperty("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8");
        connection.setConnectTimeout(10000);
        connection.setReadTimeout(30000);
        return connection;
    }

    private String resolveReferer(String target) {
        try {
            String host = URI.create(target).getHost();
            if (host != null && (host.contains("douyin") || host.contains("byteimg") || host.contains("snssdk"))) {
                return "https://www.douyin.com/";
            }
        } catch (Exception ignored) {
        }
        return "https://www.xiaohongshu.com/";
    }

    private String normalizeImageUrl(String url) {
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
            return lower.contains("xiaohongshu.com")
                    || lower.contains("xhscdn.com")
                    || lower.contains("douyinpic.com")
                    || lower.contains("douyin.com")
                    || lower.contains("byteimg.com")
                    || lower.contains("ibyteimg.com")
                    || lower.contains("snssdk.com");
        } catch (Exception e) {
            return false;
        }
    }
}
