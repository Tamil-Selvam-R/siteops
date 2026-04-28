package com.buildsmart.siteops.notification.dto;

import com.buildsmart.siteops.enums.NotificationCategory;

import java.time.LocalDateTime;

public record NotificationResponse(
        String notificationId,
        String userId,
        String message,
        LocalDateTime createdDate,
        boolean isRead,
        String taskId,
        String projectId,
        /** Category: SITE_LOG / ISSUE / RESOURCE_REQUEST / SAFETY / GENERAL */
        NotificationCategory category,
        /** ApprovalId linked to this notification – PM uses this to approve/reject. */
        String approvalId
) {
}



