package com.dmnrules.decision.api;

import com.dmnrules.decision.dashboard.AuditSummaryDto;
import com.dmnrules.decision.dashboard.AuditSummaryService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/** Read-only aggregates over the audit tables for the audit explorer. */
@RestController
@RequestMapping("/api/audit")
public class AuditController {

    private final AuditSummaryService auditSummaryService;

    public AuditController(AuditSummaryService auditSummaryService) {
        this.auditSummaryService = auditSummaryService;
    }

    /** Whole UTC days, {@code from} and {@code to} both inclusive. */
    @GetMapping("/summary")
    public AuditSummaryDto summary(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String modelKey) {
        return auditSummaryService.summary(from, to, modelKey);
    }
}
