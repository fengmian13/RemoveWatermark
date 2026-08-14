package com.removewatermark.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class ParseResult {
    private String title;
    private String nickName;
    /** 1=视频, 2=图集 */
    private Integer type;
    private String videoUrl;
    private List<String> imageList;
}
