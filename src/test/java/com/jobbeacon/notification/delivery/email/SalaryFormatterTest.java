package com.jobbeacon.notification.delivery.email;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Same outputs as the frontend's formatSalaryRange. */
class SalaryFormatterTest {

    @Test
    void vndInMillions() {
        assertThat(SalaryFormatter.format(10_000_000L, 25_000_000L, "VND")).isEqualTo("10 - 25 triệu");
        assertThat(SalaryFormatter.format(12_500_000L, 12_500_000L, null)).isEqualTo("12.5 triệu");
        assertThat(SalaryFormatter.format(null, 30_000_000L, "vnd")).isEqualTo("Đến 30 triệu");
        assertThat(SalaryFormatter.format(15_000_000L, null, "VND")).isEqualTo("Từ 15 triệu");
    }

    @Test
    void smallVndAmountsInFull() {
        assertThat(SalaryFormatter.format(25_000L, 40_000L, "VND")).isEqualTo("25.000 - 40.000 đ");
    }

    @Test
    void otherCurrenciesInFullWithTheirCode() {
        assertThat(SalaryFormatter.format(1500L, 2000L, "USD")).isEqualTo("1,500 - 2,000 USD");
    }

    @Test
    void negotiableWithoutBounds() {
        assertThat(SalaryFormatter.format(null, 0L, "VND")).isEqualTo("Thỏa thuận");
    }
}
