package com.jaram.be.project.dto;

import com.jaram.be.project.RecruitStatus;

// 상세. 목록 행에 본문과 보는 사람 기준 값이 더해진다.
// mine=내 글인가, applied=내가 신청했는가 — 둘 다 비로그인이면 null (StudyResponse.apply 와 같다).
public record ProjectPostDetail(
        String id,
        String title,
        String content,
        String author,
        Integer authorGen,
        String contestUrl,
        int cur,
        int cap,
        String deadline,
        RecruitStatus status,
        String createdAt,
        String updatedAt,
        Boolean mine,
        Boolean applied) {
}
