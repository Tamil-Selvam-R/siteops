package com.buildsmart.siteops.enums;

/**
 * PM review status for a daily site log.
 * PENDING  — Submitted by SE, waiting for PM review.
 * APPROVED — PM accepted the log as accurate.
 * REJECTED — PM rejected the log with comments (SE must resubmit corrections).
 */
public enum SiteLogReviewStatus {
    PENDING,
    APPROVED,
    REJECTED
}
