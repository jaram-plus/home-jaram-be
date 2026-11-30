package com.jaram.be.project;

import com.jaram.be.common.ApiException;
import com.jaram.be.common.ClubTime;
import com.jaram.be.member.Member;
import com.jaram.be.member.MemberRepository;
import com.jaram.be.project.dto.*;
import com.jaram.be.security.authz.Eligibility;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 프로젝트 게시판. 글 작성·수정·삭제와 참여 신청·취소.
 *
 * 누가 할 수 있는가(작성자·운영자)는 컨트롤러의 @PreAuthorize 가 정한다 — 여기는
 * 무엇이 성립하는가(마감·중복·본인 글)만 본다. 그 판정도 ProjectRecruitPolicy 에
 * 묻는다.
 */
@Service
public class ProjectService {

    static final int MAX_PAGE_SIZE = 50;

    private static final Sort NEWEST_FIRST =
            Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));

    private final ProjectPostRepository posts;
    private final ProjectApplicationRepository applications;
    private final MemberRepository members;
    private final ProjectRecruitPolicy policy;
    private final Eligibility eligibility;

    public ProjectService(ProjectPostRepository posts, ProjectApplicationRepository applications,
                          MemberRepository members, ProjectRecruitPolicy policy,
                          Eligibility eligibility) {
        this.posts = posts;
        this.applications = applications;
        this.members = members;
        this.policy = policy;
        this.eligibility = eligibility;
    }

    // ── 목록 ──

    /** page 는 1부터. 범위 밖이면 422 — 0 이나 음수를 조용히 1 로 고치면 화면 버그가 숨는다. */
    @Transactional(readOnly = true)
    public ProjectPostPage list(int page, int size) {
        if (page < 1) {
            throw validation("page", "1 이상이어야 합니다.");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw validation("size", "1 이상 %d 이하여야 합니다.".formatted(MAX_PAGE_SIZE));
        }
        Page<ProjectPost> rows = posts.findAll(PageRequest.of(page - 1, size, NEWEST_FIRST));
        List<ProjectPost> content = rows.getContent();

        List<String> ids = content.stream().map(ProjectPost::getId).toList();
        Map<String, Long> counts = ids.isEmpty() ? Map.of()
                : applications.countByPostIds(ids).stream().collect(Collectors.toMap(
                        ProjectApplicationRepository.PostCount::getPostId,
                        ProjectApplicationRepository.PostCount::getCount));
        Map<String, Member> authors = membersById(
                content.stream().map(ProjectPost::getAuthorId).distinct().toList());
        LocalDate today = ClubTime.today();

        List<ProjectPostSummary> items = content.stream().map(p -> {
            int cur = counts.getOrDefault(p.getId(), 0L).intValue();
            Member a = authors.get(p.getAuthorId());
            return new ProjectPostSummary(
                    p.getId(), p.getTitle(),
                    a == null ? null : a.getName(), a == null ? null : a.getGen(),
                    p.getContestUrl(), cur, p.getCapacity(), p.getDeadline().toString(),
                    policy.statusOf(p, cur, today), p.getCreatedAt().toString());
        }).toList();
        return new ProjectPostPage(items, page, size, (int) rows.getTotalElements());
    }

    // ── 상세 ──

    /** viewerId 가 null 이면 비로그인 — mine·applied 가 null 이 된다. */
    @Transactional(readOnly = true)
    public ProjectPostDetail detail(String postId, String viewerId) {
        return toDetail(load(postId), viewerId);
    }

    // ── 작성·수정·삭제 ──

    @Transactional
    public ProjectPostDetail create(ProjectPostRequest req, String authorId) {
        eligibility.requireActive(authorId);
        LocalDate deadline = parseDeadline(req.deadline());
        requireNotPast(deadline);
        ProjectPost saved = posts.save(ProjectPost.create(
                req.title(), req.content(), blankToNull(req.contestUrl()),
                req.capacity(), deadline, authorId));
        return toDetail(saved, authorId);
    }

    /**
     * 작성자만 부른다(@PreAuthorize). 마감일은 바꿀 때만 오늘 이후인지 본다 — 이미 지난
     * 마감일을 그대로 둔 채 본문만 고치는 것까지 막을 이유는 없다.
     *
     * 모집 인원은 지금 신청 인원보다 작게 둘 수 없다. 신청 = 참여 확정이라, 줄이면
     * 이미 확정된 사람을 내보내야 하는데 그 기능은 없다.
     */
    @Transactional
    public ProjectPostDetail update(String postId, ProjectPostRequest req, String editorId) {
        ProjectPost p = load(postId);
        LocalDate deadline = parseDeadline(req.deadline());
        if (!deadline.equals(p.getDeadline())) requireNotPast(deadline);
        int cur = applications.countByPostId(postId);
        if (req.capacity() < cur) {
            throw validation("capacity", "현재 신청 인원(%d명)보다 작게 줄일 수 없습니다.".formatted(cur));
        }
        p.edit(req.title(), req.content(), blankToNull(req.contestUrl()), req.capacity(), deadline);
        return toDetail(p, editorId);
    }

    /** 작성자 또는 운영자(PROJECT_POST_DELETE)가 부른다. 그 글의 신청도 함께 지운다. */
    @Transactional
    public void delete(String postId) {
        ProjectPost p = load(postId);
        applications.deleteAll(applications.findByPostIdOrderByCreatedAtAsc(postId));
        posts.delete(p);
    }

    // ── 참여 신청·취소 ──

    /**
     * 게시물 행을 잠근 뒤 센다 — 마지막 한 자리에 두 명이 동시에 들어와도 정원을 넘지
     * 않고, 같은 사람이 두 번 눌러도 유니크 제약이 500 으로 터지기 전에 409 가 된다.
     */
    @Transactional
    public void apply(String postId, String applicantId) {
        eligibility.requireActive(applicantId);   // 조회보다 먼저다 — StudyService.apply 와 같다
        ProjectPost p = posts.findByIdForUpdate(postId).orElseThrow(this::notFound);
        policy.requireCanApply(p, applicantId,
                applications.existsByPostIdAndApplicantId(postId, applicantId),
                applications.countByPostId(postId), ClubTime.today());
        applications.save(ProjectApplication.create(postId, applicantId));
    }

    /** 마감 뒤에도 취소할 수 있다. 정원이 차서 마감된 글은 자리가 나면 다시 모집 중이 된다. */
    @Transactional
    public void cancel(String postId, String applicantId) {
        load(postId);
        ProjectApplication mine = applications.findByPostIdAndApplicantId(postId, applicantId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_APPLIED",
                        "신청한 내역이 없습니다."));
        applications.delete(mine);
    }

    /** 신청자 목록. 누가 볼 수 있는지는 @projectAccess.canViewApplicants 가 정한다. 신청 순. */
    @Transactional(readOnly = true)
    public List<ProjectApplicant> applicants(String postId) {
        load(postId);
        List<ProjectApplication> rows = applications.findByPostIdOrderByCreatedAtAsc(postId);
        Map<String, Member> byId = membersById(
                rows.stream().map(ProjectApplication::getApplicantId).toList());
        return rows.stream()
                .map(a -> {
                    Member m = byId.get(a.getApplicantId());
                    return m == null ? null : new ProjectApplicant(
                            m.getName(), m.getGen(), m.getEmail(), a.getCreatedAt().toString());
                })
                .filter(Objects::nonNull)
                .toList();
    }

    // ── 헬퍼 ──

    private ProjectPostDetail toDetail(ProjectPost p, String viewerId) {
        int cur = applications.countByPostId(p.getId());
        Member a = p.getAuthorId() == null ? null : members.findById(p.getAuthorId()).orElse(null);
        return new ProjectPostDetail(
                p.getId(), p.getTitle(), p.getContent(),
                a == null ? null : a.getName(), a == null ? null : a.getGen(),
                p.getContestUrl(), cur, p.getCapacity(), p.getDeadline().toString(),
                policy.statusOf(p, cur, ClubTime.today()),
                p.getCreatedAt().toString(), p.getUpdatedAt().toString(),
                viewerId == null ? null : p.isAuthor(viewerId),
                viewerId == null ? null : applications.existsByPostIdAndApplicantId(p.getId(), viewerId));
    }

    private Map<String, Member> membersById(List<String> ids) {
        return members.findAllById(ids).stream()
                .collect(Collectors.toMap(Member::getId, Function.identity()));
    }

    private LocalDate parseDeadline(String raw) {
        try {
            return LocalDate.parse(raw);
        } catch (DateTimeParseException e) {
            throw validation("deadline", "YYYY-MM-DD 형식의 날짜여야 합니다.");
        }
    }

    private void requireNotPast(LocalDate deadline) {
        if (deadline.isBefore(ClubTime.today())) {
            throw validation("deadline", "마감일은 오늘 이후여야 합니다.");
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private ProjectPost load(String id) {
        return posts.findById(id).orElseThrow(this::notFound);
    }

    private ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "게시물을 찾을 수 없습니다.");
    }

    private static ApiException validation(String field, String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION",
                "입력값을 확인해 주세요.", Map.of(field, message));
    }
}
