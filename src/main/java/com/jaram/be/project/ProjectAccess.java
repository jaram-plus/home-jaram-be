package com.jaram.be.project;

import com.jaram.be.security.CurrentMember;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/**
 * 3층 조건 — 게시물과의 관계를 본다. "본인 글만 수정"은 모두가 갖는 능력에 대상만
 * 제한하는 것이라 Permission 으로 표현할 수 없다. StudyAccess·SeminarAccessPolicy 와
 * 같은 모양이다.
 *
 * 없는 게시물이면 false 라 404 가 아니라 403 이 된다. 다른 소유자 게이트와 같다.
 */
@Component("projectAccess")
public class ProjectAccess {

    private final ProjectPostRepository posts;
    private final ProjectRecruitPolicy policy;

    public ProjectAccess(ProjectPostRepository posts, ProjectRecruitPolicy policy) {
        this.posts = posts;
        this.policy = policy;
    }

    public boolean isAuthor(String postId, Authentication auth) {
        String me = idOf(auth);
        if (me == null) return false;
        return posts.findById(postId).map(p -> p.isAuthor(me)).orElse(false);
    }

    /** 누가 신청자 목록을 보는가는 모집 규칙이라 ProjectRecruitPolicy 에 묻는다. */
    public boolean canViewApplicants(String postId, Authentication auth) {
        String me = idOf(auth);
        if (me == null) return false;
        return posts.findById(postId).map(p -> policy.canViewApplicants(p, me)).orElse(false);
    }

    private String idOf(Authentication auth) {
        if (auth == null || !(auth.getPrincipal() instanceof CurrentMember me)) return null;
        return me.id();
    }
}
