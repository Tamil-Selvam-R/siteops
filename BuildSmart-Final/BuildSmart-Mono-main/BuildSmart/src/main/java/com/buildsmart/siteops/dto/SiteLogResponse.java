package com.buildsmart.siteops.dto;

import com.buildsmart.siteops.enums.SiteLogReviewStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

public record SiteLogResponse(
        String logId,
        String projectId,
        LocalDate logDate,
        String activities,
        String issuesSummary,
        BigDecimal progressPercent,
        String submittedBy,
        LocalDateTime submittedAt,
        SiteLogReviewStatus reviewStatus,
        String reviewedBy,
        LocalDateTime reviewedAt,
        String reviewerComments,
        String photoUrl,
        /** Approval ID (APRSE001) – PM uses this to approve/reject. */
        String approvalId,
        /** 0 = original, 1+ = revised after rejection. */
        int revisionNumber,
        /** SE's note explaining what changed in the latest revision. */
        String revisionNote
) {}


