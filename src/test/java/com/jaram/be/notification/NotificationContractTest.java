package com.jaram.be.notification;

import com.atlassian.oai.validator.OpenApiInteractionValidator;
import com.atlassian.oai.validator.report.LevelResolver;
import com.atlassian.oai.validator.report.ValidationReport;
import com.atlassian.oai.validator.restassured.OpenApiValidationFilter;
import com.jaram.be.member.Member;
import com.jaram.be.member.MemberApproval;
import com.jaram.be.member.MemberDepartment;
import com.jaram.be.member.MemberGrade;
import com.jaram.be.member.MemberRepository;
import com.jaram.be.member.MemberStatus;
import com.jaram.be.member.MemberTitle;
import com.jaram.be.notification.dto.NotificationPage;
import com.jaram.be.security.JwtProvider;
import com.jaram.be.support.PostgresTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.util.List;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.nullValue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class NotificationContractTest extends PostgresTest {

    private static final String INBOX = "/api/notifications";

    @LocalServerPort int port;
    @Autowired MemberRepository members;
    @Autowired NotificationRepository notifications;
    @Autowired NotificationStore store;
    @Autowired JwtProvider jwt;

    // swagger-request-validator 2.43.0 misparses OAS 3.1 string path parameters as JSON.
    private final OpenApiValidationFilter validation = new OpenApiValidationFilter(
            OpenApiInteractionValidator.createForSpecificationUrl("openapi/openapi.yaml")
                    .withLevelResolver(LevelResolver.create()
                            .withLevel("validation.request.parameter.schema.invalidJson", ValidationReport.Level.IGNORE)
                            .build())
                    .build());

    private String token;
    private UUID ownedId;
    private UUID otherId;

    @BeforeEach
    void setUp() {
        members.deleteAll();
        Member owner = activeMember("2023012345");
        Member other = activeMember("2023012346");
        token = jwt.generate(owner.getId(), owner.getName(), owner.getEmail());
        ownedId = seedNotification(owner);
        otherId = seedNotification(other);
    }

    @Test
    void inboxIsPrivateAndReadingUpdatesTheCountOnlyOnce() {
        given().port(port).filter(validation).header("Authorization", "Bearer " + token)
                .when().get(INBOX)
                .then().statusCode(200)
                .body("totalElements", equalTo(1))
                .body("items.id", equalTo(List.of(ownedId.toString())))
                .body("items[0].readAt", nullValue())
                .body("items[0].targetPath", equalTo("/study"));

        assertUnreadCount(1);

        given().port(port).filter(validation).header("Authorization", "Bearer " + token)
                .when().patch(INBOX + "/{id}/read", otherId)
                .then().statusCode(404).body("code", equalTo("NOT_FOUND"));
        assertThat(notifications.findById(otherId).orElseThrow().getReadAt()).isNull();

        readOwnedNotification();
        assertUnreadCount(0);

        String readAt = given().port(port).filter(validation).header("Authorization", "Bearer " + token)
                .when().get(INBOX)
                .then().statusCode(200)
                .extract().path("items[0].readAt");
        assertThat(readAt).isNotBlank();

        readOwnedNotification();
        given().port(port).filter(validation).header("Authorization", "Bearer " + token)
                .when().get(INBOX)
                .then().statusCode(200).body("items[0].readAt", equalTo(readAt));
    }

    @Test
    void everyOperationRequiresAuthentication() {
        given().port(port).when().get(INBOX).then().statusCode(401);
        given().port(port).when().get(INBOX + "/stream").then().statusCode(401);
        given().port(port).when().get(INBOX + "/unread-count").then().statusCode(401);
        given().port(port).when().patch(INBOX + "/{id}/read", ownedId).then().statusCode(401);
    }

    @Test
    void signupApprovalCompletesOnlyTheMatchingAlertAndReadsItForTheApprover() {
        Member president = officer("2023012347", MemberTitle.PRESIDENT);
        Member vicePresident = officer("2023012348", MemberTitle.VICE_PRESIDENT);
        String presidentToken = tokenFor(president);
        String viceToken = tokenFor(vicePresident);
        Member first = pendingMember("2026012341");
        Member second = pendingMember("2026012342");
        Member third = pendingMember("2026012343");
        for (Member applicant : List.of(first, second, third)) {
            store.save(signupEvent(applicant, president, vicePresident));
        }

        approve(presidentToken, second);
        NotificationPage.Item presidentAlert = signupAlert(presidentToken, second);
        NotificationPage.Item viceAlert = signupAlert(viceToken, second);
        assertThat(presidentAlert.signupApproved()).isTrue();
        assertThat(presidentAlert.readAt()).isNotNull();
        assertThat(viceAlert.signupApproved()).isTrue();
        assertThat(viceAlert.readAt()).isNull();
        assertThat(signupAlert(presidentToken, first).signupApproved()).isFalse();
        assertThat(signupAlert(presidentToken, third).signupApproved()).isFalse();
        assertUnreadCount(presidentToken, 2);
        assertUnreadCount(viceToken, 3);

        approve(viceToken, second);
        assertThat(signupAlert(presidentToken, second).readAt()).isEqualTo(presidentAlert.readAt());
        assertUnreadCount(viceToken, 3);
        given().port(port).filter(validation).header("Authorization", "Bearer " + viceToken)
                .when().patch(INBOX + "/{id}/read", viceAlert.id()).then().statusCode(204);
        assertUnreadCount(viceToken, 2);
    }

    @Test
    void lateSignupNotificationUsesTheCommittedApproval() {
        Member president = officer("2023012347", MemberTitle.PRESIDENT);
        Member vicePresident = officer("2023012348", MemberTitle.VICE_PRESIDENT);
        Member applicant = pendingMember("2026012341");
        approve(tokenFor(president), applicant);
        store.save(signupEvent(applicant, president, vicePresident));

        NotificationPage.Item presidentAlert = signupAlert(tokenFor(president), applicant);
        NotificationPage.Item viceAlert = signupAlert(tokenFor(vicePresident), applicant);
        assertThat(presidentAlert.signupApproved()).isTrue();
        assertThat(presidentAlert.readAt()).isNotNull();
        assertThat(viceAlert.signupApproved()).isTrue();
        assertThat(viceAlert.readAt()).isNull();
    }

    @Test
    void paginationAndInvalidParametersFollowTheContract() {
        given().port(port).filter(validation).header("Authorization", "Bearer " + token).queryParam("page", 1).queryParam("size", 1)
                .when().get(INBOX)
                .then().statusCode(200)
                .body("page", equalTo(1)).body("size", equalTo(1))
                .body("totalElements", equalTo(1)).body("items", equalTo(List.of()));

        given().port(port).header("Authorization", "Bearer " + token).queryParam("size", 101)
                .when().get(INBOX).then().statusCode(422).body("code", equalTo("VALIDATION"));
        given().port(port).header("Authorization", "Bearer " + token).queryParam("page", "abc")
                .when().get(INBOX).then().statusCode(422).body("code", equalTo("VALIDATION"));
        given().port(port).header("Authorization", "Bearer " + token)
                .when().patch(INBOX + "/{id}/read", "invalid")
                .then().statusCode(422).body("code", equalTo("VALIDATION"));
    }

    private void assertUnreadCount(int count) {
        assertUnreadCount(token, count);
    }

    private void assertUnreadCount(String accessToken, int count) {
        given().port(port).filter(validation).header("Authorization", "Bearer " + accessToken)
                .when().get(INBOX + "/unread-count")
                .then().statusCode(200).body("count", equalTo(count));
    }

    private void approve(String accessToken, Member applicant) {
        given().port(port).filter(validation).header("Authorization", "Bearer " + accessToken)
                .when().post("/api/admin/members/{id}/approve", applicant.getId()).then().statusCode(200);
    }

    private NotificationPage.Item signupAlert(String accessToken, Member applicant) {
        NotificationPage inbox = given().port(port).filter(validation).header("Authorization", "Bearer " + accessToken)
                .when().get(INBOX).then().statusCode(200).extract().as(NotificationPage.class);
        return inbox.items().stream().filter(item -> item.resourceId().equals(applicant.getId()))
                .findFirst().orElseThrow();
    }

    private String tokenFor(Member member) {
        return jwt.generate(member.getId(), member.getName(), member.getEmail());
    }

    private Member officer(String studentId, MemberTitle title) {
        Member member = activeMember(studentId);
        member.assignTerm(MemberDepartment.LEADERSHIP, title, 41);
        return members.save(member);
    }

    private Member pendingMember(String studentId) {
        return members.save(Member.newPending("신청자", studentId, studentId + "@hanyang.ac.kr", "hash"));
    }

    private NotificationEvent signupEvent(Member applicant, Member president, Member vicePresident) {
        return NotificationEvent.create(NotificationType.SIGNUP_REQUESTED, applicant.getId(), applicant.getId(),
                List.of(president.getId(), vicePresident.getId()));
    }

    private void readOwnedNotification() {
        given().port(port).filter(validation).header("Authorization", "Bearer " + token)
                .when().patch(INBOX + "/{id}/read", ownedId)
                .then().statusCode(204);
    }

    private Member activeMember(String studentId) {
        Member member = Member.newPending("테스트 회원", studentId, studentId + "@hanyang.ac.kr", "hash");
        member.setApproval(MemberApproval.APPROVED);
        member.setStatus(MemberStatus.ACTIVE);
        member.setGrade(MemberGrade.ASSOCIATE);
        member.setGen(41);
        return members.save(member);
    }

    private UUID seedNotification(Member member) {
        NotificationEvent event = NotificationEvent.create(
                NotificationType.STUDY_APPROVED, "application-id", "study-id", List.of(member.getId()));
        return notifications.save(Notification.create(event, member.getId())).getId();
    }
}
