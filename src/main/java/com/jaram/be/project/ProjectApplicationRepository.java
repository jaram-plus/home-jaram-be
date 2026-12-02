package com.jaram.be.project;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 신청 인원을 세는 곳은 countByPostId 와 countByPostIds 둘뿐이다. 승인 단계가 생겨
 * "확정된 신청만 센다"로 바뀌면 이 두 메서드만 고친다.
 */
public interface ProjectApplicationRepository extends JpaRepository<ProjectApplication, String> {

    Optional<ProjectApplication> findByPostIdAndApplicantId(String postId, String applicantId);

    boolean existsByPostIdAndApplicantId(String postId, String applicantId);

    int countByPostId(String postId);

    List<ProjectApplication> findByPostIdOrderByCreatedAtAsc(String postId);

    List<ProjectApplication> findByPostIdIn(Collection<String> postIds);

    List<ProjectApplication> findByApplicantId(String applicantId);

    /** 목록 한 페이지의 신청 수를 한 번에 센다. 행마다 세면 페이지 크기만큼 쿼리가 나간다. */
    @Query("select a.postId as postId, count(a) as count from ProjectApplication a"
            + " where a.postId in :postIds group by a.postId")
    List<PostCount> countByPostIds(@Param("postIds") Collection<String> postIds);

    interface PostCount {
        String getPostId();
        long getCount();
    }
}
