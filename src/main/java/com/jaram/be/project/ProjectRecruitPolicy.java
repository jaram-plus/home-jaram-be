package com.jaram.be.project;

import com.jaram.be.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

/**
 * 모집 규칙을 한 곳에 모은다. MVP 에서 임시로 정한 것들이라 바뀔 가능성이 높다 —
 * 바꿀 때 이 파일만 고치면 되도록, 서비스와 권한 빈은 판단을 여기에 묻기만 한다.
 *
 * 지금 규칙:
 * - 신청 수가 모집 인원에 닿거나 마감일이 지나면 마감이다 (마감일 당일까지는 모집 중).
 * - 마감된 글, 본인 글에는 신청할 수 없다. 한 사람은 한 글에 한 번만 신청한다.
 * - 신청자 목록은 작성자만 본다.
 *
 * 오늘 날짜를 인자로 받는 것은 판정을 시계에서 떼어 두려는 것이다. 부르는 쪽이
 * ClubTime.today() 를 넘긴다.
 */
@Component
public class ProjectRecruitPolicy {

    public RecruitStatus statusOf(ProjectPost post, int appliedCount, LocalDate today) {
        if (appliedCount >= post.getCapacity()) return RecruitStatus.CLOSED;
        if (today.isAfter(post.getDeadline())) return RecruitStatus.CLOSED;
        return RecruitStatus.RECRUITING;
    }

    /**
     * 순서가 규칙이다. 이미 신청한 사람이 자기 신청으로 정원을 채운 뒤 다시 누르면
     * "마감"이 아니라 "이미 신청함"을 봐야 한다 — 그래서 중복을 마감보다 먼저 본다.
     */
    public void requireCanApply(ProjectPost post, String applicantId, boolean alreadyApplied,
                                int appliedCount, LocalDate today) {
        if (post.isAuthor(applicantId)) {
            throw new ApiException(HttpStatus.CONFLICT, "AUTHOR_SELF", "본인 글에는 신청할 수 없습니다.");
        }
        if (alreadyApplied) {
            throw new ApiException(HttpStatus.CONFLICT, "ALREADY_APPLIED", "이미 신청한 글입니다.");
        }
        if (statusOf(post, appliedCount, today) == RecruitStatus.CLOSED) {
            throw new ApiException(HttpStatus.CONFLICT, "RECRUIT_CLOSED", "모집이 마감된 글입니다.");
        }
    }

    public boolean canViewApplicants(ProjectPost post, String memberId) {
        return post.isAuthor(memberId);
    }
}
