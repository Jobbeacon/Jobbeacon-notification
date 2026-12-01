package com.jobbeacon.notification.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.jobbeacon.notification.config.EmailProperties;
import com.jobbeacon.notification.delivery.PermanentDeliveryException;
import com.jobbeacon.notification.delivery.RetryableDeliveryException;
import jakarta.mail.Address;
import jakarta.mail.SendFailedException;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailParseException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;

class SmtpEmailProviderTest {

    private static final String FROM = "JobBeacon <no-reply@jobbeacon.local>";
    private static final EmailMessage MESSAGE = new EmailMessage("an@example.com", "Chào", "<p>Hi</p>");

    private final JavaMailSender mailSender = mock(JavaMailSender.class);
    private SmtpEmailProvider provider;

    @BeforeEach
    void setUp() {
        when(mailSender.createMimeMessage()).thenAnswer(call -> new MimeMessage(Session.getInstance(new Properties())));
        provider = new SmtpEmailProvider(mailSender, new EmailProperties(FROM));
    }

    @Test
    void fromAddressIsValidatedAtStartup() {
        assertThat(SmtpEmailProvider.parseFrom(" " + FROM + " ").getAddress()).isEqualTo("no-reply@jobbeacon.local");
        assertThatThrownBy(() -> SmtpEmailProvider.parseFrom(null)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> SmtpEmailProvider.parseFrom(" ")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new SmtpEmailProvider(mailSender, new EmailProperties("not an address@")))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void sendsFromTheConfiguredAddress() throws Exception {
        provider.send(MESSAGE);

        ArgumentCaptor<MimeMessage> sent = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender).send(sent.capture());
        assertThat(((InternetAddress) sent.getValue().getFrom()[0]).getAddress()).isEqualTo("no-reply@jobbeacon.local");
        assertThat(sent.getValue().getSubject()).isEqualTo("Chào");
    }

    @Test
    void unparsableRecipientIsPermanentAndNotSent() {
        EmailMessage twoRecipients = new EmailMessage("a@example.com, b@example.com", "s", "h");

        assertThatThrownBy(() -> provider.send(twoRecipients)).isInstanceOf(PermanentDeliveryException.class);
        verify(mailSender, never()).send(any(MimeMessage.class));
    }

    @Test
    void recipientRejectedByTheServerIsPermanent() throws Exception {
        Address[] invalid = {new InternetAddress("ghost@example.com")};
        SendFailedException rejected = new SendFailedException("550 unknown user", null, null, null, invalid);
        doThrow(new MailSendException(Map.of("message", rejected))).when(mailSender).send(any(MimeMessage.class));

        assertThatThrownBy(() -> provider.send(MESSAGE)).isInstanceOf(PermanentDeliveryException.class);
    }

    @Test
    void otherSendFailuresAreRetryable() {
        doThrow(new MailSendException("Connection refused")).when(mailSender).send(any(MimeMessage.class));
        assertThatThrownBy(() -> provider.send(MESSAGE)).isInstanceOf(RetryableDeliveryException.class);

        SendFailedException noInvalidAddress = new SendFailedException("421 try later");
        doThrow(new MailSendException(Map.of("message", noInvalidAddress))).when(mailSender).send(any(MimeMessage.class));
        assertThatThrownBy(() -> provider.send(MESSAGE)).isInstanceOf(RetryableDeliveryException.class);
    }

    @Test
    void authenticationFailureIsRetryable() {
        doThrow(new MailAuthenticationException("535 bad credentials")).when(mailSender).send(any(MimeMessage.class));

        assertThatThrownBy(() -> provider.send(MESSAGE)).isInstanceOf(RetryableDeliveryException.class);
    }

    @Test
    void messageThatCannotBeBuiltIsPermanent() {
        doThrow(new MailParseException("bad header")).when(mailSender).send(any(MimeMessage.class));

        assertThatThrownBy(() -> provider.send(MESSAGE)).isInstanceOf(PermanentDeliveryException.class);
    }
}
