package com.buildsmart.siteops.dto;

import com.buildsmart.siteops.enums.ApprovalReferenceType;
import com.buildsmart.siteops.enums.SiteOpsApprovalStatus;

import java.time.LocalDateTime;

public record SiteOpsApprovalResponse(
        String approvalId,
        ApprovalReferenceType referenceType,
        String referenceId,
        String projectId,
        String requestedBy,
        SiteOpsApprovalStatus status,
        LocalDateTime createdAt,
        String actionedBy,
        LocalDateTime actionedAt,
        String comments,
        String assignedResourceId,
        int revisionNumber
) {}

