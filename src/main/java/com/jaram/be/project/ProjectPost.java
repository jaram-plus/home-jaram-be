package com.jaram.be.project;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * 공모전·대회 팀원 모집 글. 모집 상태(RECRUITING/CLOSED)는 저장하지 않는다 —
 * 신청 수와 마감일에서 ProjectRecruitPolicy 가 파생한다. 저장하면 마감일이 지난 것을
 * 바꿔 줄 스케줄러와, 취소로 자리가 났을 때 다시 열어 줄 코드가 따로 필요해진다.
 */
@Entity
@Table(name = "project_post")
public class ProjectPost {

    @Id
    private String id;

    private String title;

    @Column(length = 5000)
    private String content;

    @Column(length = 500)
    private String contestUrl;    // nullable

    /** 작성자를 뺀 모집 인원. 신청 수가 여기에 닿으면 마감이다. */
    private Integer capacity;

    /** 이 날까지(학회 시간대 기준) 모집한다. */
    private LocalDate deadline;

    private String authorId;

    private Instant createdAt = Instant.now();
    private Instant updatedAt = Instant.now();

    protected ProjectPost() { }

    public static ProjectPost create(String title, String content, String contestUrl,
                                     Integer capacity, LocalDate deadline, String authorId) {
        ProjectPost p = new ProjectPost();
        p.id = UUID.randomUUID().toString();
        p.title = title;
        p.content = content;
        p.contestUrl = contestUrl;
        p.capacity = capacity;
        p.deadline = deadline;
        p.authorId = authorId;
        p.createdAt = Instant.now();
        p.updatedAt = p.createdAt;
        return p;
    }

    /** 작성 때 적은 다섯 칸을 다시 적는다. 작성자와 작성 시각은 건드리지 않는다. */
    public void edit(String title, String content, String contestUrl,
                     Integer capacity, LocalDate deadline) {
        this.title = title;
        this.content = content;
        this.contestUrl = contestUrl;
        this.capacity = capacity;
        this.deadline = deadline;
        this.updatedAt = Instant.now();
    }

    public boolean isAuthor(String memberId) {
        return memberId != null && memberId.equals(authorId);
    }

    public String getId() { return id; }
    public String getTitle() { return title; }
    public String getContent() { return content; }
    public String getContestUrl() { return contestUrl; }
    public Integer getCapacity() { return capacity; }
    public LocalDate getDeadline() { return deadline; }
    public String getAuthorId() { return authorId; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
