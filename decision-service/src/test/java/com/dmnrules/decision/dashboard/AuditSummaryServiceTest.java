package com.dmnrules.decision.dashboard;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuditSummaryServiceTest {

    @Test
    void dayCountIsInclusiveAndBounded() {
        LocalDate d = LocalDate.of(2026, 11, 1);
        assertThat(AuditSummaryService.dayCount(d, d)).isEqualTo(1);
        assertThat(AuditSummaryService.dayCount(d, d.plusDays(6))).isEqualTo(7);
        assertThat(AuditSummaryService.dayCount(d, d.plusDays(AuditSummaryService.MAX_DAYS - 1)))
                .isEqualTo(AuditSummaryService.MAX_DAYS);

        assertThatThrownBy(() -> AuditSummaryService.dayCount(d, d.minusDays(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AuditSummaryService.dayCount(d, d.plusDays(AuditSummaryService.MAX_DAYS)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AuditSummaryService.dayCount(null, d))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
