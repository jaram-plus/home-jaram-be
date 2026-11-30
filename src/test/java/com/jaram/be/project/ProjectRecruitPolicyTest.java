package com.jaram.be.project;

import com.jaram.be.common.ApiException;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 모집 규칙 자체. 시계와 DB 없이 판정만 본다. */
class ProjectRecruitPolicyTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 30);

    private final ProjectRecruitPolicy policy = new ProjectRecruitPolicy();

    private ProjectPost post(int capacity, LocalDate deadline) {
        return ProjectPost.create("제목", "본문", null, capacity, deadline, "author");
    }

    @Test
    void recruitingWhileSeatsLeftAndDeadlineNotPassed() {
        assertThat(policy.statusOf(post(3, TODAY), 2, TODAY)).isEqualTo(RecruitStatus.RECRUITING);
    }

    /** 마감일 당일까지는 모집 중이다. 다음 날부터 마감이다. */
    @Test
    void deadlineDayIsStillOpen() {
        assertThat(policy.statusOf(post(3, TODAY), 0, TODAY)).isEqualTo(RecruitStatus.RECRUITING);
        assertThat(policy.statusOf(post(3, TODAY), 0, TODAY.plusDays(1))).isEqualTo(RecruitStatus.CLOSED);
    }

    @Test
    void fullPostIsClosed() {
        assertThat(policy.statusOf(post(3, TODAY.plusDays(7)), 3, TODAY)).isEqualTo(RecruitStatus.CLOSED);
    }

    @Test
    void authorCannotApplyToOwnPost() {
        assertThatThrownBy(() -> policy.requireCanApply(post(3, TODAY), "author", false, 0, TODAY))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo("AUTHOR_SELF"));
    }

    /** 자기 신청으로 정원을 채운 사람이 다시 누르면 '마감'이 아니라 '이미 신청함'을 본다. */
    @Test
    void duplicateIsReportedBeforeClosed() {
        assertThatThrownBy(() -> policy.requireCanApply(post(1, TODAY), "me", true, 1, TODAY))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo("ALREADY_APPLIED"));
    }

    @Test
    void closedPostRejectsApplication() {
        assertThatThrownBy(() -> policy.requireCanApply(post(1, TODAY), "me", false, 1, TODAY))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo("RECRUIT_CLOSED"));
    }

    @Test
    void onlyAuthorSeesApplicants() {
        ProjectPost p = post(3, TODAY);
        assertThat(policy.canViewApplicants(p, "author")).isTrue();
        assertThat(policy.canViewApplicants(p, "someone")).isFalse();
        assertThat(policy.canViewApplicants(p, null)).isFalse();
    }
}
