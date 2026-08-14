package com.removewatermark.controller;

import com.removewatermark.dto.ApiResponse;
import com.removewatermark.dto.ParseRequest;
import com.removewatermark.dto.ParseResult;
import com.removewatermark.service.VideoParseService;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class VideoController {

    private final VideoParseService videoParseService;

    @PostMapping("/parse")
    public ApiResponse<ParseResult> parse(@RequestBody ParseRequest request) {
        if (request == null || !StringUtils.hasText(request.getText())) {
            return ApiResponse.fail("请输入分享链接或分享文本");
        }
        ParseResult result = videoParseService.parseVideo(request.getText().trim());
        if (result == null) {
            return ApiResponse.fail("解析失败，请检查链接是否有效或平台是否支持");
        }
        return ApiResponse.ok(result);
    }

    @GetMapping("/health")
    public ApiResponse<String> health() {
        return ApiResponse.ok("ok");
    }
}
