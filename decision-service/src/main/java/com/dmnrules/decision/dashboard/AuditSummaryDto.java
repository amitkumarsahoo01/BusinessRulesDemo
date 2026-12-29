package com.dmnrules.decision.dashboard;

import java.time.LocalDate;
import java.util.List;

/**
 * Aggregates for the audit explorer over whole UTC days {@code [from, to]} (both inclusive).
 * {@code daily} has exactly one entry per day, oldest first, including days with no executions.
 */
public record AuditSummaryDto(
        LocalDate from,
        LocalDate to,
        long total,
        long succeeded,
        long failed,
        double avgDurationMs,
        double p95DurationMs,
        List<ExecutionStatsDto.DailyBucket> daily,
        List<ExecutionStatsDto.ModelBreakdown> byModel,
        List<VersionBreakdown> byVersion,
        List<CallerBreakdown> byCaller,
        List<ExecutionStatsDto.OutcomeBreakdown> outcomes,
        List<RuleHit> ruleHits) {

    public record VersionBreakdown(String modelKey, String version, long total, long failed) {
    }

    public record CallerBreakdown(String caller, long total, long failed) {
    }

    /** {@code rule} is the decision-table row number as recorded in the execution trace. */
    public record RuleHit(String modelKey, String version, String decision, int rule, long count) {
    }
}
