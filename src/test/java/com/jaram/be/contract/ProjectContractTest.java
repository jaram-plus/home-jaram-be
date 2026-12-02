package com.jaram.be.contract;

import com.atlassian.oai.validator.OpenApiInteractionValidator;
import com.atlassian.oai.validator.report.LevelResolver;
import com.atlassian.oai.validator.report.ValidationReport;
import com.atlassian.oai.validator.restassured.OpenApiValidationFilter;
import com.jaram.be.common.ClubTime;
import com.jaram.be.member.Member;
import com.jaram.be.project.ProjectApplication;
import com.jaram.be.project.ProjectApplicationRepository;
import com.jaram.be.project.ProjectPost;
import com.jaram.be.project.ProjectPostRepository;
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
import static org.hamcrest.Matchers.equalTo;

/** 프로젝트 게시판의 여덟 operation 이 FE 계약(docs/api/openapi.yaml)과 맞는지 하나씩 본다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ProjectContractTest extends PostgresTest {

    @LocalServerPort int port;
    @Autowired ProjectPostRepository posts;
    @Autowired ProjectApplicationRepository applications;
    @Autowired Actors actors;

    // swagger-request-validator 2.43.0 mis-handles OAS 3.1 `type: string` path parameters
    // (see SeminarContractTest); downgrade only that spurious request-param error.
    private final OpenApiValidationFilter validation = new OpenApiValidationFilter(
            OpenApiInteractionValidator.createForSpecificationUrl("openapi/openapi.yaml")
                    .withLevelResolver(LevelResolver.create()
                            .withLevel("validation.request.parameter.schema.invalidJson",
                                    ValidationReport.Level.IGNORE)
                            .build())
                    .build());

    private Member author, other;
    private ProjectPost post;

    @BeforeEach void setup() {
        RestAssured.port = port;
        clean();
        author = actors.save(Role.MEMBER);
        other = actors.save(Role.MEMBER);
        post = posts.save(ProjectPost.create("공모전 팀원 모집", "본문", "https://example.com",
                3, ClubTime.today().plusDays(7), author.getId()));
    }

    @AfterEach void cleanup() { clean(); }

    private void clean() {
        applications.deleteAll();
        posts.deleteAll();
    }

    private RequestSpecification as(Member m) {
        return given().filter(validation)
                .header("Authorization", "Bearer " + actors.tokenFor(m))
                .contentType("application/json");
    }

    private Map<String, Object> body() {
        return Map.of("title", "해커톤 팀원", "content", "같이 나가실 분", "contestUrl", "",
                "capacity", 4, "deadline", ClubTime.today().plusDays(10).toString());
    }

    @Test
    void listMatchesContract() {
        given().filter(validation)
                .when().get("/api/projects?page=1&size=10")
                .then().statusCode(200)
                .body("total", equalTo(1))
                .body("items.size()", equalTo(1));
    }

    @Test
    void detailMatchesContractAnonymously() {
        given().filter(validation)
                .when().get("/api/projects/" + post.getId())
                .then().statusCode(200);
    }

    @Test
    void detailMatchesContractSignedIn() {
        as(author).when().get("/api/projects/" + post.getId())
                .then().statusCode(200)
                .body("mine", equalTo(true))
                .body("applied", equalTo(false));
    }

    @Test
    void createMatchesContract() {
        as(author).body(body())
                .when().post("/api/projects")
                .then().statusCode(201);
    }

    @Test
    void updateMatchesContract() {
        as(author).body(body())
                .when().put("/api/projects/" + post.getId())
                .then().statusCode(200);
    }

    @Test
    void deleteMatchesContract() {
        as(author).when().delete("/api/projects/" + post.getId())
                .then().statusCode(204);
    }

    @Test
    void applyMatchesContract() {
        as(other).when().post("/api/projects/" + post.getId() + "/applications")
                .then().statusCode(201);
    }

    @Test
    void cancelMatchesContract() {
        applications.save(ProjectApplication.create(post.getId(), other.getId()));

        as(other).when().delete("/api/projects/" + post.getId() + "/applications/me")
                .then().statusCode(204);
    }

    @Test
    void applicantsMatchContract() {
        applications.save(ProjectApplication.create(post.getId(), other.getId()));

        as(author).when().get("/api/projects/" + post.getId() + "/applications")
                .then().statusCode(200)
                .body("size()", equalTo(1));
    }
}
