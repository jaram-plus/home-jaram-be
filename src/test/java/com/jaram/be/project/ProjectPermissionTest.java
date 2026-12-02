package com.jaram.be.project;

import com.jaram.be.common.ClubTime;
import com.jaram.be.member.Member;
import com.jaram.be.security.authz.Role;
import com.jaram.be.support.Actors;
import com.jaram.be.support.PostgresTest;
import io.restassured.RestAssured;
import io.restassured.specification.RequestSpecification;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;

/**
 * 누가 무엇을 할 수 있는가 — 게이트가 컨트롤러의 @PreAuthorize 와 SecurityConfig 에
 * 있으므로 HTTP 로 본다. 규칙 자체(마감·중복)는 ProjectServiceTest 가 본다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ProjectPermissionTest extends PostgresTest {

    @LocalServerPort int port;
    @Autowired ProjectPostRepository posts;
    @Autowired ProjectApplicationRepository applications;
    @Autowired Actors actors;

    private Member author, other;
    private String authorToken, otherToken;
    private ProjectPost post;

    @BeforeEach void setup() {
        RestAssured.port = port;
        clean();
        author = actors.save(Role.MEMBER);
        other = actors.save(Role.MEMBER);
        authorToken = actors.tokenFor(author);
        otherToken = actors.tokenFor(other);
        post = posts.save(ProjectPost.create("공모전 팀원 모집", "본문", "https://example.com",
                3, ClubTime.today().plusDays(7), author.getId()));
    }

    @AfterEach void cleanup() { clean(); }

    private void clean() {
        applications.deleteAll();
        posts.deleteAll();
    }

    private RequestSpecification as(String token) {
        return given().header("Authorization", "Bearer " + token).contentType("application/json");
    }

    private Map<String, Object> body() {
        return Map.of("title", "고친 제목", "content", "고친 본문", "contestUrl", "",
                "capacity", 4, "deadline", ClubTime.today().plusDays(10).toString());
    }

    // ── 공개 조회 ──

    @Test
    void anonymousCanReadListAndDetail() {
        given().when().get("/api/projects")
                .then().statusCode(200)
                .body("total", equalTo(1))
                .body("page", equalTo(1))
                .body("items[0].status", equalTo("RECRUITING"))
                .body("items[0].cur", equalTo(0))
                .body("items[0].cap", equalTo(3));

        given().when().get("/api/projects/" + post.getId())
                .then().statusCode(200)
                .body("contestUrl", equalTo("https://example.com"))
                .body("mine", nullValue())
                .body("applied", nullValue());
    }

    @Test
    void detailTellsTheViewerWhetherItIsTheirsAndWhetherTheyApplied() {
        as(authorToken).when().get("/api/projects/" + post.getId())
                .then().statusCode(200).body("mine", equalTo(true)).body("applied", equalTo(false));
    }

    /** 목록·상세를 연 permitAll 이 작성자 전용 신청자 목록까지 열면 안 된다. */
    @Test
    void anonymousCannotWriteApplyOrSeeApplicants() {
        given().contentType("application/json").body(body())
                .when().post("/api/projects").then().statusCode(401);
        given().when().post("/api/projects/" + post.getId() + "/applications").then().statusCode(401);
        given().when().get("/api/projects/" + post.getId() + "/applications").then().statusCode(401);
    }

    @Test
    void createIs201WithDetail() {
        as(otherToken).body(body()).when().post("/api/projects")
                .then().statusCode(201)
                .body("mine", equalTo(true))
                .body("contestUrl", nullValue())
                .body("status", equalTo("RECRUITING"));
    }

    @Test
    void invalidBodyIs422WithFieldErrors() {
        as(otherToken).body(Map.of("title", "", "content", "본문", "contestUrl", "ftp://x",
                        "capacity", 0, "deadline", ClubTime.today().toString()))
                .when().post("/api/projects")
                .then().statusCode(422)
                .body("code", equalTo("VALIDATION"))
                .body("fieldErrors", hasKey("title"))
                .body("fieldErrors", hasKey("contestUrl"))
                .body("fieldErrors", hasKey("capacity"));
    }

    @Test
    void capacityOver30Is422() {
        as(otherToken).body(Map.of("title", "제목", "content", "본문", "contestUrl", "",
                        "capacity", 31, "deadline", ClubTime.today().plusDays(10).toString()))
                .when().post("/api/projects")
                .then().statusCode(422)
                .body("code", equalTo("VALIDATION"))
                .body("fieldErrors", hasKey("capacity"));
    }

    // ── 수정 ──

    @Test
    void authorCanEditOwnPost() {
        as(authorToken).body(body()).when().put("/api/projects/" + post.getId())
                .then().statusCode(200).body("title", equalTo("고친 제목")).body("cap", equalTo(4));
    }

    @Test
    void otherMemberCannotEditSomeoneElsesPost() {
        as(otherToken).body(body()).when().put("/api/projects/" + post.getId())
                .then().statusCode(403).body("code", equalTo("FORBIDDEN"));
        assertThat(posts.findById(post.getId()).orElseThrow().getTitle()).isEqualTo("공모전 팀원 모집");
    }

    /** 운영자는 삭제만 한다. 남의 글 내용을 바꾸지는 못한다. */
    @Test
    void officerCannotEditSomeoneElsesPost() {
        as(actors.officer()).body(body()).when().put("/api/projects/" + post.getId())
                .then().statusCode(403);
    }

    // ── 삭제 ──

    @Test
    void authorCanDeleteOwnPost() {
        as(authorToken).when().delete("/api/projects/" + post.getId()).then().statusCode(204);
        assertThat(posts.findById(post.getId())).isEmpty();
    }

    @Test
    void otherMemberCannotDeleteSomeoneElsesPost() {
        as(otherToken).when().delete("/api/projects/" + post.getId())
                .then().statusCode(403).body("code", equalTo("FORBIDDEN"));
        assertThat(posts.findById(post.getId())).isPresent();
    }

    /** 운영자 = 임기 직책 전부(OFFICER_BASE). 가장 낮은 직책 하나와 회장으로 본다. */
    @Test
    void officerCanDeleteAnyPost() {
        as(actors.token(Role.FINANCE_STAFF)).when().delete("/api/projects/" + post.getId())
                .then().statusCode(204);
        assertThat(posts.findById(post.getId())).isEmpty();

        ProjectPost another = posts.save(ProjectPost.create("또 다른 글", "본문", null,
                2, ClubTime.today().plusDays(3), author.getId()));
        as(actors.officer()).when().delete("/api/projects/" + another.getId()).then().statusCode(204);
    }

    @Test
    void officerDeletingMissingPostIsNotFound() {
        as(actors.officer()).when().delete("/api/projects/no-such-post")
                .then().statusCode(404).body("code", equalTo("NOT_FOUND"));
    }

    // ── 신청·취소·신청자 목록 ──

    @Test
    void applyThenCancel() {
        String path = "/api/projects/" + post.getId() + "/applications";
        as(otherToken).when().post(path).then().statusCode(201);
        as(otherToken).when().post(path).then().statusCode(409).body("code", equalTo("ALREADY_APPLIED"));
        as(authorToken).when().post(path).then().statusCode(409).body("code", equalTo("AUTHOR_SELF"));

        given().when().get("/api/projects").then().body("items[0].cur", equalTo(1));

        as(otherToken).when().delete(path + "/me").then().statusCode(204);
        as(otherToken).when().delete(path + "/me").then().statusCode(404).body("code", equalTo("NOT_APPLIED"));
    }

    @Test
    void onlyAuthorSeesApplicants() {
        String path = "/api/projects/" + post.getId() + "/applications";
        as(otherToken).when().post(path).then().statusCode(201);

        as(authorToken).when().get(path)
                .then().statusCode(200)
                .body("$", hasSize(1))
                .body("[0].name", equalTo(other.getName()))
                .body("[0].email", equalTo(other.getEmail()));

        as(otherToken).when().get(path).then().statusCode(403);
        as(actors.officer()).when().get(path).then().statusCode(403);
    }
}
