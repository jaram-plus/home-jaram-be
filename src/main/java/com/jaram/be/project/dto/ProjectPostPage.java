package com.jaram.be.project.dto;

import java.util.List;

// 목록 한 페이지. 모양은 AdminListResponse 와 같다 (page 는 1부터).
public record ProjectPostPage(
        List<ProjectPostSummary> items,
        int page,
        int size,
        int total) {
}
