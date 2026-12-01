
package com.jaram.be.notification;

import com.jaram.be.member.Member;
import com.jaram.be.member.MemberRepository;
import com.jaram.be.notification.push.PushDelivery;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class NotificationStore {

    private final MemberRepository memberRepository;
    private final NotificationRepository notificationRepository;

    private final ApplicationEventPublisher events;

    @Transactional
    public void save(NotificationEvent event) {
        if (event.recipientIds().isEmpty()) {
            return;
        }

        Set<String> recipientIds = new HashSet<>(event.recipientIds());
        Set<String> memberIdsToLock = new HashSet<>(recipientIds);
        boolean signup = event.type() == NotificationType.SIGNUP_REQUESTED;
        if (signup) memberIdsToLock.add(event.resourceId());

        // Lock in member ID order to serialize approval and prevent duplicate deliveries.
        List<Member> lockedMembers = memberRepository.findAllByIdForUpdate(memberIdsToLock);
        Member applicant = signup ? lockedMembers.stream()
                .filter(member -> member.getId().equals(event.resourceId()))
                .findFirst().orElse(null) : null;
        boolean approved = applicant != null && applicant.isSignupApproved();

        Set<String> existingRecipientIds = notificationRepository
                .findRecipientIdsByEventId(event.eventId());

        List<Notification> newNotifications = lockedMembers.stream()
                .filter(member -> recipientIds.contains(member.getId()))
                .filter(member -> !existingRecipientIds.contains(member.getId()))
                .map(member -> Notification.create(event, member.getId()))
                .toList();

        if (approved) {
            newNotifications.forEach(notification -> notification.completeSignup(applicant.getSignupApprovedBy()));
        }
        for (Notification notification : notificationRepository.saveAll(newNotifications)) {
            events.publishEvent(new NotificationStreams.Changed(notification.getRecipientId(), notification.getId()));
            if (!approved) {
                events.publishEvent(new PushDelivery(notification.getId(), notification.getRecipientId(),
                        new PushDelivery.Payload(notification.getTitle(), notification.getMessage(),
                                notification.getTargetPath())));
            }
        }
    }
}
