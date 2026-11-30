package com.jaram.be.project;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ProjectPostRepository extends JpaRepository<ProjectPost, String> {

    /**
     * 신청 직전에 게시물 행을 잠근다. 마지막 한 자리에 두 명이 동시에 들어와도
     * 한 명은 앞사람의 신청이 끝난 뒤에 세므로 정원을 넘지 않는다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from ProjectPost p where p.id = :id")
    Optional<ProjectPost> findByIdForUpdate(@Param("id") String id);

    List<ProjectPost> findByAuthorId(String authorId);
}
