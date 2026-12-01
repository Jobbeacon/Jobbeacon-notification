package com.jobbeacon.notification.contact;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;

class UserContactServiceTest {

    private final UserContactRepository repository = mock(UserContactRepository.class);
    private final UserContactService service = new UserContactService(repository);

    @Test
    void trimsValuesAndDefaultsMissingStatusToInactive() {
        UUID userId = UUID.randomUUID();
        service.upsert(new UserUpsertedPayload(userId, " uid ", " a@example.com ", "  Ann  ", null, null));
        verify(repository).upsert(eq(userId), eq("uid"), eq("a@example.com"), eq("Ann"), eq("INACTIVE"), eq("USER"), any());
    }

    @Test
    void cutsLongDisplayName() {
        assertThat(UserContactService.normalizeDisplayName("x".repeat(200))).hasSize(150);
        assertThat(UserContactService.normalizeDisplayName("   ")).isNull();
        assertThat(UserContactService.normalizeDisplayName("x".repeat(149) + "😀")).hasSize(149);
    }

    @Test
    void rejectsTooLongEmailWithoutRetry() {
        String email = "a".repeat(250) + "@example.com";
        assertThatThrownBy(() -> service.upsert(new UserUpsertedPayload(UUID.randomUUID(), "uid", email, null, "ACTIVE", null)))
            .isInstanceOf(AmqpRejectAndDontRequeueException.class);
        verify(repository, never()).upsert(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void rejectsMissingEmail() {
        assertThatThrownBy(() -> service.upsert(new UserUpsertedPayload(UUID.randomUUID(), "uid", " ", null, "ACTIVE", null)))
            .isInstanceOf(AmqpRejectAndDontRequeueException.class);
    }
}
