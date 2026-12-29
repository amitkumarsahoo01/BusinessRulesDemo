package com.dmnrules.decision.dashboard;

import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

/** Read-only aggregates for the audit explorer (summary, by rule, by date). Never writes. */
@Service
public class AuditSummaryService {

    public static final int MAX_DAYS = 366;

    private final DashboardRepository repository;

    public AuditSummaryService(DashboardRepository repository) {
        this.repository = repository;
    }

    static int dayCount(LocalDate from, LocalDate to) {
        if (from == null || to == null) {
            throw new IllegalArgumentException("from and to are required (yyyy-MM-dd)");
        }
        if (to.isBefore(from)) {
            throw new IllegalArgumentException("to must not be before from");
        }
        long days = ChronoUnit.DAYS.between(from, to) + 1;
        if (days > MAX_DAYS) {
            throw new IllegalArgumentException("a range can cover at most " + MAX_DAYS + " days");
        }
        return (int) days;
    }

    public AuditSummaryDto summary(LocalDate fromDay, LocalDate toDay, String modelKey) {
        int days = dayCount(fromDay, toDay);
        Instant from = fromDay.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant to = toDay.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();

        DashboardRepository.Totals totals = repository.totals(from, to, modelKey);
        return new AuditSummaryDto(
                fromDay, toDay,
                totals.total(), totals.total() - totals.failed(), totals.failed(),
                totals.avgDurationMs(), totals.p95DurationMs(),
                DashboardService.fillDays(fromDay, days, repository.dailyByModel(from, to, modelKey)),
                repository.activityByModel(from, to, modelKey).stream()
                        .map(a -> new ExecutionStatsDto.ModelBreakdown(a.modelKey(), a.total(), a.failed(),
                                a.avgDurationMs()))
                        .toList(),
                repository.byVersion(from, to, modelKey).stream()
                        .map(v -> new AuditSummaryDto.VersionBreakdown(v.modelKey(), v.version(), v.total(), v.failed()))
                        .toList(),
                repository.byCaller(from, to, modelKey).stream()
                        .map(c -> new AuditSummaryDto.CallerBreakdown(c.caller(), c.total(), c.failed()))
                        .toList(),
                DashboardService.outcomes(repository.stringOutcomes(from, to, modelKey)),
                repository.ruleHits(from, to, modelKey).stream()
                        .map(h -> new AuditSummaryDto.RuleHit(h.modelKey(), h.version(), h.decision(), h.rule(),
                                h.count()))
                        .toList());
    }
}
