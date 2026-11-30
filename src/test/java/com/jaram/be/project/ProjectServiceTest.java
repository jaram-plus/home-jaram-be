package com.jaram.be.project;

import com.jaram.be.common.ApiException;
import com.jaram.be.common.ClubTime;
import com.jaram.be.member.Member;
import com.jaram.be.member.MemberRepository;
import com.jaram.be.member.MemberStatus;
import com.jaram.be.project.dto.ProjectPostDetail;
import com.jaram.be.project.dto.ProjectPostPage;
import com.jaram.be.project.dto.ProjectPostRequest;
import com.jaram.be.security.authz.Role;
import com.jaram.be.support.Actors;
import com.jaram.be.support.PostgresTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 서비스 규칙 — 마감·중복·본인 글·취소·수정 제약. 누가 부를 수 있는가(작성자·운영자)는
 * 컨트롤러 게이트라 ProjectPermissionTest 가 HTTP 로 본다.
 */
@SpringBootTest
class ProjectServiceTest extends PostgresTest {

    @Autowired ProjectService service;
    @Autowired ProjectPostRepository posts;
    @Autowired ProjectApplicationRepository applications;
    @Autowired MemberRepository members;
    @Autowired Actors actors;

    private Member author, alice, bob;

    @BeforeEach void setup() {
        clean();
        author = actors.save(Role.MEMBER);
        alice = actors.save(Role.MEMBER);
        bob = actors.save(Role.MEMBER);
    }

    @AfterEach void cleanup() { clean(); }

    private void clean() {
        applications.deleteAll();
        posts.deleteAll();
    }

    private static LocalDate today() { return ClubTime.today(); }

    private ProjectPostRequest request(int capacity, LocalDate deadline) {
        return new ProjectPostRequest("해커톤 팀원 구합니다", "백엔드 한 명 구해요",
                "https://contest.example.com/2026", capacity, deadline.toString());
    }

    private ProjectPostDetail create(int capacity) {
        return service.create(request(capacity, today().plusDays(7)), author.getId());
    }

    private static void assertCode(ThrowingCallable call, String code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getCode()).isEqualTo(code));
    }

    // ── 작성 ──

    @Test
    void createdPostIsRecruitingWithNoApplicants() {
        ProjectPostDetail d = create(3);
        assertThat(d.status()).isEqualTo(RecruitStatus.RECRUITING);
        assertThat(d.cur()).isZero();
        assertThat(d.cap()).isEqualTo(3);
        assertThat(d.contestUrl()).isEqualTo("https://contest.example.com/2026");
        assertThat(d.author()).isEqualTo(author.getName());
        assertThat(d.mine()).isTrue();
        assertThat(d.applied()).isFalse();
    }

    @Test
    void blankContestUrlIsStoredAsNoLink() {
        ProjectPostDetail d = service.create(new ProjectPostRequest("제목", "본문", "", 2,
                today().plusDays(1).toString()), author.getId());
        assertThat(d.contestUrl()).isNull();
    }

    @Test
    void deadlineInThePastIsRejected() {
        assertCode(() -> service.create(request(3, today().minusDays(1)), author.getId()), "VALIDATION");
    }

    @Test
    void malformedDeadlineIsAValidationErrorNotAServerError() {
        assertCode(() -> service.create(
                new ProjectPostRequest("제목", "본문", null, 2, "2026-02-30"), author.getId()),
                "VALIDATION");
    }

    @Test
    void reregistrationTargetCannotWrite() {
        author.setStatus(MemberStatus.REREGISTER);
        members.save(author);
        assertCode(() -> create(3), "REREGISTRATION_REQUIRED");
    }

    // ── 신청 ──

    @Test
    void applyingCountsTowardCapacity() {
        String id = create(3).id();
        service.apply(id, alice.getId());

        ProjectPostDetail seenByAlice = service.detail(id, alice.getId());
        assertThat(seenByAlice.cur()).isEqualTo(1);
        assertThat(seenByAlice.applied()).isTrue();
        assertThat(seenByAlice.mine()).isFalse();
    }

    @Test
    void duplicateApplicationIsRejected() {
        String id = create(3).id();
        service.apply(id, alice.getId());

        assertCode(() -> service.apply(id, alice.getId()), "ALREADY_APPLIED");
        assertThat(applications.countByPostId(id)).isEqualTo(1);
    }

    @Test
    void authorCannotApplyToOwnPost() {
        String id = create(3).id();
        assertCode(() -> service.apply(id, author.getId()), "AUTHOR_SELF");
    }

    @Test
    void fullPostIsClosedAndRejectsApplication() {
        String id = create(1).id();
        service.apply(id, alice.getId());

        assertThat(service.detail(id, null).status()).isEqualTo(RecruitStatus.CLOSED);
        assertCode(() -> service.apply(id, bob.getId()), "RECRUIT_CLOSED");
    }

    /** 마감일이 지난 글은 서비스로 만들 수 없으니 저장소에 직접 넣는다. */
    @Test
    void postPastDeadlineIsClosedAndRejectsApplication() {
        ProjectPost expired = posts.save(ProjectPost.create(
                "지난 공모전", "본문", null, 5, today().minusDays(1), author.getId()));

        assertThat(service.detail(expired.getId(), null).status()).isEqualTo(RecruitStatus.CLOSED);
        assertCode(() -> service.apply(expired.getId(), alice.getId()), "RECRUIT_CLOSED");
    }

    @Test
    void applyingToMissingPostIsNotFound() {
        assertCode(() -> service.apply("no-such-post", alice.getId()), "NOT_FOUND");
    }

    @Test
    void reregistrationTargetCannotApply() {
        String id = create(3).id();
        alice.setStatus(MemberStatus.REREGISTER);
        members.save(alice);
        assertCode(() -> service.apply(id, alice.getId()), "REREGISTRATION_REQUIRED");
    }

    // ── 취소 ──

    @Test
    void cancellingAllowsApplyingAgain() {
        String id = create(3).id();
        service.apply(id, alice.getId());
        service.cancel(id, alice.getId());

        assertThat(service.detail(id, alice.getId()).applied()).isFalse();
        service.apply(id, alice.getId());
        assertThat(service.detail(id, null).cur()).isEqualTo(1);
    }

    @Test
    void cancellingFreesASeatAndReopensAFullPost() {
        String id = create(1).id();
        service.apply(id, alice.getId());
        service.cancel(id, alice.getId());

        assertThat(service.detail(id, null).status()).isEqualTo(RecruitStatus.RECRUITING);
        service.apply(id, bob.getId());
    }

    @Test
    void cancellingWithoutApplicationIsNotApplied() {
        String id = create(3).id();
        assertCode(() -> service.cancel(id, alice.getId()), "NOT_APPLIED");
    }

    // ── 수정 ──

    @Test
    void capacityCannotDropBelowCurrentApplicants() {
        String id = create(3).id();
        service.apply(id, alice.getId());
        service.apply(id, bob.getId());

        assertCode(() -> service.update(id, request(1, today().plusDays(7)), author.getId()),
                "VALIDATION");
        ProjectPostDetail ok = service.update(id, request(2, today().plusDays(7)), author.getId());
        assertThat(ok.cap()).isEqualTo(2);
        assertThat(ok.status()).isEqualTo(RecruitStatus.CLOSED);
    }

    /** 이미 지난 마감일을 그대로 두고 본문만 고치는 것은 된다. 바꾼다면 오늘 이후여야 한다. */
    @Test
    void unchangedPastDeadlineMayStayButNewOneMustNotBePast() {
        ProjectPost expired = posts.save(ProjectPost.create(
                "지난 공모전", "본문", null, 5, today().minusDays(3), author.getId()));

        service.update(expired.getId(), request(5, today().minusDays(3)), author.getId());
        assertCode(() -> service.update(expired.getId(), request(5, today().minusDays(1)), author.getId()),
                "VALIDATION");

        ProjectPostDetail reopened = service.update(expired.getId(), request(5, today()), author.getId());
        assertThat(reopened.status()).isEqualTo(RecruitStatus.RECRUITING);
    }

    // ── 삭제 ──

    @Test
    void deletingPostRemovesItsApplications() {
        String id = create(3).id();
        service.apply(id, alice.getId());

        service.delete(id);

        assertThat(posts.findById(id)).isEmpty();
        assertThat(applications.countByPostId(id)).isZero();
        assertCode(() -> service.detail(id, null), "NOT_FOUND");
    }

    // ── 목록 ──

    @Test
    void listPagesNewestFirstWithCountsAndStatus() throws InterruptedException {
        String first = create(1).id();
        Thread.sleep(5);   // createdAt 정렬이 같은 시각에 묶이지 않게
        String second = create(3).id();
        Thread.sleep(5);
        String third = create(3).id();
        service.apply(first, alice.getId());

        ProjectPostPage p1 = service.list(1, 2);
        assertThat(p1.total()).isEqualTo(3);
        assertThat(p1.items()).extracting("id").containsExactly(third, second);

        ProjectPostPage p2 = service.list(2, 2);
        assertThat(p2.items()).hasSize(1);
        assertThat(p2.items().get(0).id()).isEqualTo(first);
        assertThat(p2.items().get(0).cur()).isEqualTo(1);
        assertThat(p2.items().get(0).cap()).isEqualTo(1);
        assertThat(p2.items().get(0).status()).isEqualTo(RecruitStatus.CLOSED);
    }

    @Test
    void pageOutOfRangeIsValidationError() {
        assertCode(() -> service.list(0, 10), "VALIDATION");
        assertCode(() -> service.list(1, 0), "VALIDATION");
        assertCode(() -> service.list(1, ProjectService.MAX_PAGE_SIZE + 1), "VALIDATION");
    }
}
