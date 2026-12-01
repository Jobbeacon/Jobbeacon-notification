package com.jobbeacon.notification.contact;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class UserContactTest {

    @Test
    void placeholderAndBlankEmailsAreNotDeliverable() {
        assertThat(contact("a@example.com").hasDeliverableEmail()).isTrue();
        assertThat(contact("uid@firebase.local").hasDeliverableEmail()).isFalse();
        assertThat(contact("UID@FIREBASE.LOCAL").hasDeliverableEmail()).isFalse();
        assertThat(contact(" ").hasDeliverableEmail()).isFalse();
    }

    @Test
    void unknownStatusIsNotActive() {
        assertThat(UserStatus.parse("active")).isEqualTo(UserStatus.ACTIVE);
        assertThat(UserStatus.parse("SUSPENDED")).isEqualTo(UserStatus.INACTIVE);
        assertThat(UserStatus.parse(null)).isEqualTo(UserStatus.INACTIVE);
        assertThat(UserStatus.parse(" ")).isEqualTo(UserStatus.INACTIVE);
    }

    private static UserContact contact(String email) {
        UserContact contact = new UserContact();
        contact.setEmail(email);
        return contact;
    }
}
