package com.jaram.be.project.dto;

// 작성자에게만 보이는 신청자 한 명. 승인 단계 없이 곧 팀원이라 연락할 이메일을 싣는다.
// appliedAt=ISO instant.
public record ProjectApplicant(
        String name,
        Integer gen,
        String email,
        String appliedAt) {
}
