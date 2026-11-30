package com.jaram.be.project;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/**
 * 게시물 참여 신청. MVP 에서는 행이 있으면 곧 참여 확정이다(작성자 승인 없음).
 *
 * 승인 단계가 생기면 StudyApplication 처럼 status 를 더하고, 인원을 세는
 * ProjectApplicationRepository 의 count 쿼리를 확정 상태로 좁힌다.
 */
@Entity
@Table(name = "project_application",
       uniqueConstraints = @UniqueConstraint(columnNames = {"postId", "applicantId"}))
public class ProjectApplication {

    @Id
    private String id;

    private String postId;
    private String applicantId;

    private Instant createdAt = Instant.now();

    protected ProjectApplication() { }

    public static ProjectApplication create(String postId, String applicantId) {
        ProjectApplication a = new ProjectApplication();
        a.id = UUID.randomUUID().toString();
        a.postId = postId;
        a.applicantId = applicantId;
        a.createdAt = Instant.now();
        return a;
    }

    public String getId() { return id; }
    public String getPostId() { return postId; }
    public String getApplicantId() { return applicantId; }
    public Instant getCreatedAt() { return createdAt; }
}
