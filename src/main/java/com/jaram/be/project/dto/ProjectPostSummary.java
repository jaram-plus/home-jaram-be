package com.jaram.be.project.dto;

import com.jaram.be.project.RecruitStatus;

// 목록 행. author=작성자 이름, cur=신청 인원, cap=모집 인원, deadline=ISO date,
// createdAt=ISO instant. 이름 짓기는 StudyResponse(cur/cap)를 따른다.
public record ProjectPostSummary(
        String id,
        String title,
        String author,
        Integer authorGen,
        String contestUrl,
        int cur,
        int cap,
        String deadline,
        RecruitStatus status,
        String createdAt) {
}
