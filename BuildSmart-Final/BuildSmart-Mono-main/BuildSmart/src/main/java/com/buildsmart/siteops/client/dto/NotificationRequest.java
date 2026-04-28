package com.buildsmart.siteops.client.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * DTO for sending notifications to PM service via Feign.
 * SiteOps sends this when a new approval is created.
 * PM will create the notification in PM database.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class NotificationRequest {
    private String userId;           // Target user ID (e.g., "PM-CHEBS26001")
    private String approvalId;       // The approval ID that triggered the notification
    private String projectId;        // Project ID
    private String message;          // Notification message
    private String type;             // Type: SITE_LOG, ISSUE, RESOURCE_REQUEST
    private String relatedApprovalId; // For tracking the approval
}

