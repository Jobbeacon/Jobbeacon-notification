package com.jobbeacon.notification.delivery;

import static org.assertj.core.api.Assertions.assertThat;

import com.jobbeacon.notification.config.DeliveryProperties;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class DeliveryPropertiesTest {

    private final DeliveryProperties properties = new DeliveryProperties(true, Duration.ofSeconds(5), 50, 6,
        Duration.ofMinutes(5), Duration.ofSeconds(30), Duration.ofMinutes(10));

    @Test
    void backoffDoublesPerAttemptAndIsCapped() {
        assertThat(properties.backoffAfter(1)).isEqualTo(Duration.ofSeconds(30));
        assertThat(properties.backoffAfter(2)).isEqualTo(Duration.ofSeconds(60));
        assertThat(properties.backoffAfter(3)).isEqualTo(Duration.ofSeconds(120));
        assertThat(properties.backoffAfter(10)).isEqualTo(Duration.ofMinutes(10));
        assertThat(properties.backoffAfter(1000)).isEqualTo(Duration.ofMinutes(10));
    }
}
