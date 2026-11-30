package com.jaram.be.project;

import com.jaram.be.project.dto.*;
import com.jaram.be.security.CurrentMember;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 프로젝트 게시판. 경로는 아직 OpenAPI 계약에 없다 — 모양은
 * docs/superpowers/specs/2026-11-30-project-board-design.md 의 제안을 따른다.
 */
@RestController
@RequestMapping("/api/projects")
public class ProjectController {

    private final ProjectService service;

    public ProjectController(ProjectService service) { this.service = service; }

    // 공개. page 는 1부터 (AdminResourceController 와 같다).
    @GetMapping
    public ProjectPostPage list(@RequestParam(defaultValue = "1") int page,
                                @RequestParam(defaultValue = "10") int size) {
        return service.list(page, size);
    }

    // 공개. 비로그인이면 principal 이 null 이고 mine·applied 도 null 이다.
    @GetMapping("/{id}")
    public ProjectPostDetail detail(@PathVariable String id,
                                    @AuthenticationPrincipal CurrentMember me) {
        return service.detail(id, me == null ? null : me.id());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ProjectPostDetail create(@Valid @RequestBody ProjectPostRequest req,
                                    @AuthenticationPrincipal CurrentMember me) {
        return service.create(req, me.id());
    }

    // 수정은 작성자만. 운영자도 남의 글 내용을 바꾸지는 않는다 — 삭제만 한다.
    @PutMapping("/{id}")
    @PreAuthorize("@projectAccess.isAuthor(#id, authentication)")
    public ProjectPostDetail update(@PathVariable String id,
                                    @Valid @RequestBody ProjectPostRequest req,
                                    @AuthenticationPrincipal CurrentMember me) {
        return service.update(id, req, me.id());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("@projectAccess.isAuthor(#id, authentication)"
            + " or hasAuthority('PROJECT_POST_DELETE')")
    public void delete(@PathVariable String id) {
        service.delete(id);
    }

    // 신청 = 참여 확정 (MVP). 막는 규칙은 ProjectRecruitPolicy 가 갖는다.
    @PostMapping("/{id}/applications")
    @ResponseStatus(HttpStatus.CREATED)
    public void apply(@PathVariable String id, @AuthenticationPrincipal CurrentMember me) {
        service.apply(id, me.id());
    }

    // 내 신청 취소. 신청 id 를 받지 않는다 — 한 글에 한 사람은 한 번뿐이라 (글, 나)로 정해진다.
    @DeleteMapping("/{id}/applications/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable String id, @AuthenticationPrincipal CurrentMember me) {
        service.cancel(id, me.id());
    }

    @GetMapping("/{id}/applications")
    @PreAuthorize("@projectAccess.canViewApplicants(#id, authentication)")
    public List<ProjectApplicant> applicants(@PathVariable String id) {
        return service.applicants(id);
    }
}
