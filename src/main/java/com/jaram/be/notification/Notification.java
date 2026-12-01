package com.jaram.be.notification;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.springframework.web.util.UriUtils;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "notification")
class Notification {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false)
    private UUID eventId;

    @Column(nullable = false)
    private String recipientId;

    @Column(nullable = false, length = 100)
    private String type;

    @Column(nullable = false)
    private String title;

    @Column(nullable = false, columnDefinition = "text")
    private String message;

    @Column(nullable = false)
    private String targetPath;

    @Column(nullable = false)
    private String resourceId;

    @Column(nullable = false)
    private Instant createdAt;

    private Instant readAt;

    @Column(nullable = false)
    private boolean signupApproved;

    private Notification(NotificationEvent event, String recipientId) {
        NotificationType notificationType = event.type();

        this.eventId = event.eventId();
        this.recipientId = recipientId;
        this.type = notificationType.routingKey();
        this.title = notificationType.getTitle();
        this.message = event.studyTitle() == null
                ? notificationType.getMessage()
                : notificationType.getMessage() + " " + event.studyTitle();
        this.targetPath = notificationType == NotificationType.STUDY_APPLICATION_REQUESTED
                ? "/study?manage=" + UriUtils.encode(event.resourceId(), StandardCharsets.UTF_8)
                : notificationType.getTargetPath();
        this.resourceId = event.resourceId();
        this.createdAt = Instant.now();
    }

    void markRead() {
        if (readAt == null) {
            readAt = Instant.now();
        }
    }

    void completeSignup(String approverId) {
        signupApproved = true;
        if (recipientId.equals(approverId)) markRead();
    }

    static Notification create(NotificationEvent event, String recipientId) {
        return new Notification(event, recipientId);
    }
}
