package com.jaram.be.project.dto;

import jakarta.validation.constraints.*;

// 작성·수정 공용. 수정도 늘 다섯 칸을 함께 보낸다 (StudyUpdateRequest 와 같은 이유).
// deadline 을 LocalDate 로 바인딩하지 않는 것은, 형식이 틀리면 역직렬화 예외가 포괄
// 핸들러에서 500 이 되기 때문이다. 문자열로 받아 서비스가 422 로 돌려준다.
public record ProjectPostRequest(
        @NotBlank @Size(max = 100) String title,
        @NotBlank @Size(max = 5000) String content,
        @Size(max = 500)
        // 빈 문자열은 "링크 없음"으로 받아 서비스가 null 로 바꾼다 — 폼이 빈 칸을 ""로 보낸다.
        @Pattern(regexp = "^$|^https?://\\S+$", message = "http:// 또는 https:// 로 시작하는 주소여야 합니다.")
        String contestUrl,
        @NotNull @Min(1) @Max(100) Integer capacity,
        @NotBlank String deadline) {
}
