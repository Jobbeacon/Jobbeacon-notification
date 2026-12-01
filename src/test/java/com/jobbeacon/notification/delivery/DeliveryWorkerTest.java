package com.jobbeacon.notification.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.jobbeacon.notification.config.DeliveryProperties;
import com.jobbeacon.notification.contact.UserContact;
import com.jobbeacon.notification.contact.UserContactService;
import com.jobbeacon.notification.contact.UserStatus;
import com.jobbeacon.notification.notification.Notification;
import com.jobbeacon.notification.notification.NotificationRepository;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DeliveryWorkerTest {

    private static final int MAX_ATTEMPTS = 3;

    private final DeliveryStateService state = mock(DeliveryStateService.class);
    private final NotificationDeliveryRepository deliveries = mock(NotificationDeliveryRepository.class);
    private final NotificationRepository notifications = mock(NotificationRepository.class);
    private final UserContactService contacts = mock(UserContactService.class);
    private final ChannelSender sender = mock(ChannelSender.class);
    private final UUID userId = UUID.randomUUID();
    private final Notification notification = new Notification();
    private final UserContact contact = new UserContact();

    @BeforeEach
    void setUp() {
        when(sender.channel()).thenReturn(DeliveryChannel.EMAIL);
        notification.setId(UUID.randomUUID());
        notification.setUserId(userId);
        when(notifications.findById(notification.getId())).thenReturn(Optional.of(notification));
        contact.setUserId(userId);
        contact.setEmail("an@example.com");
        contact.setStatus(UserStatus.ACTIVE);
        when(contacts.find(userId)).thenReturn(Optional.of(contact));
    }

    @Test
    void sendsAndMarksSentForTheClaimedAttempt() {
        UUID id = claimed(1);

        worker(Duration.ofMinutes(5)).poll();

        verify(sender).send(notification, contact);
        verify(state).markSent(id, 1);
    }

    @Test
    void inactiveUserFailsWithoutSending() {
        contact.setStatus(UserStatus.INACTIVE);
        UUID id = claimed(1);

        worker(Duration.ofMinutes(5)).poll();

        verify(state).markFailed(id, 1, DeliveryWorker.USER_INACTIVE);
        verify(sender, never()).send(any(), any());
    }

    @Test
    void placeholderEmailFailsWithoutSending() {
        contact.setEmail("uid@firebase.local");
        UUID id = claimed(1);

        worker(Duration.ofMinutes(5)).poll();

        verify(state).markFailed(id, 1, DeliveryWorker.NO_DELIVERABLE_EMAIL);
        verify(sender, never()).send(any(), any());
    }

    @Test
    void missingContactIsRetriedUntilTheLastAttempt() {
        when(contacts.find(userId)).thenReturn(Optional.empty());
        UUID early = claimed(1);
        worker(Duration.ofMinutes(5)).poll();
        verify(state).reschedule(eq(early), eq(1), any(), eq(DeliveryWorker.CONTACT_MISSING));

        UUID last = claimed(MAX_ATTEMPTS);
        worker(Duration.ofMinutes(5)).poll();
        verify(state).markFailed(eq(last), eq(MAX_ATTEMPTS), startsWith(DeliveryWorker.CONTACT_MISSING + " (gave up"));
        verify(sender, never()).send(any(), any());
    }

    @Test
    void permanentFailureIsFailedAtOnce() {
        UUID id = claimed(1);
        doThrow(new PermanentDeliveryException("Recipient rejected", null)).when(sender).send(any(), any());

        worker(Duration.ofMinutes(5)).poll();

        verify(state).markFailed(id, 1, "Recipient rejected");
        verify(state, never()).reschedule(any(), anyInt(), any(), any());
    }

    @Test
    void retryableFailureIsRescheduledWithTheClassNameWhenThereIsNoMessage() {
        UUID id = claimed(1);
        doThrow(new IllegalStateException()).when(sender).send(any(), any());

        worker(Duration.ofMinutes(5)).poll();

        verify(state).reschedule(eq(id), eq(1), any(), eq(IllegalStateException.class.getName()));
    }

    @Test
    void expiredLeaseSkipsTheSendAndRecordsNothing() {
        claimed(1);

        // A negative lease has expired before the send is reached.
        worker(Duration.ofSeconds(-1)).poll();

        verify(sender, never()).send(any(), any());
        verify(state).claimDue(anyInt(), any());
        verifyNoMoreInteractions(state);
    }

    @Test
    void rowNoLongerPendingIsSkipped() {
        UUID id = claimed(1);
        when(deliveries.findById(id)).thenReturn(Optional.of(delivery(id, 1, DeliveryStatus.SENT)));

        worker(Duration.ofMinutes(5)).poll();

        verify(sender, never()).send(any(), any());
        verify(state).claimDue(anyInt(), any());
        verifyNoMoreInteractions(state);
    }

    @Test
    void unexpectedErrorOnOneRowDoesNotStopTheBatch() {
        UUID broken = UUID.randomUUID();
        UUID fine = UUID.randomUUID();
        when(deliveries.findById(broken)).thenThrow(new IllegalStateException("boom"));
        when(deliveries.findById(fine)).thenReturn(Optional.of(delivery(fine, 1, DeliveryStatus.PENDING)));
        when(state.claimDue(anyInt(), any())).thenReturn(List.of(new ClaimedDelivery(broken, 1), new ClaimedDelivery(fine, 1)));

        worker(Duration.ofMinutes(5)).poll();

        verify(state).markSent(fine, 1);
    }

    @Test
    void resultsUseTheClaimedAttemptNotTheRowRead() {
        UUID id = claimed(2);
        // Another poller reclaimed the row after the lease ended: the row read now shows its attempt.
        when(deliveries.findById(id)).thenReturn(Optional.of(delivery(id, 3, DeliveryStatus.PENDING)));

        worker(Duration.ofMinutes(5)).poll();

        verify(state).markSent(id, 2);
    }

    @Test
    void twoSendersForOneChannelAreRejected() {
        DeliveryProperties properties = properties(Duration.ofMinutes(5));
        assertThatThrownBy(() -> new DeliveryWorker(properties, state, deliveries,
                notifications, contacts, List.of(sender, sender)))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void errorTextFallsBackToTheClassName() {
        assertThat(DeliveryWorker.errorText(new RuntimeException("smtp down"))).isEqualTo("smtp down");
        assertThat(DeliveryWorker.errorText(new RuntimeException(" "))).isEqualTo(RuntimeException.class.getName());
        assertThat(DeliveryWorker.errorText(new NullPointerException())).isEqualTo(NullPointerException.class.getName());
    }

    /** One PENDING EMAIL row whose claim brought attempts to {@code attempts}, returned by the next claim. */
    private UUID claimed(int attempts) {
        UUID id = UUID.randomUUID();
        when(deliveries.findById(id)).thenReturn(Optional.of(delivery(id, attempts, DeliveryStatus.PENDING)));
        when(state.claimDue(anyInt(), any())).thenReturn(List.of(new ClaimedDelivery(id, attempts)));
        return id;
    }

    private NotificationDelivery delivery(UUID id, int attempts, DeliveryStatus status) {
        NotificationDelivery delivery = new NotificationDelivery();
        delivery.setId(id);
        delivery.setNotificationId(notification.getId());
        delivery.setChannel(DeliveryChannel.EMAIL);
        delivery.setStatus(status);
        delivery.setAttempts(attempts);
        return delivery;
    }

    private DeliveryWorker worker(Duration lease) {
        return new DeliveryWorker(properties(lease), state, deliveries, notifications, contacts, List.of(sender));
    }

    private static DeliveryProperties properties(Duration lease) {
        return new DeliveryProperties(true, Duration.ofSeconds(5), 50, MAX_ATTEMPTS, lease,
            Duration.ofSeconds(30), Duration.ofMinutes(10));
    }
}
