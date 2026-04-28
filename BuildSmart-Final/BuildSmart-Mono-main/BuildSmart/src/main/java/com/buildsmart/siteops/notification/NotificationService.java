package com.buildsmart.siteops.notification;

import com.buildsmart.siteops.enums.NotificationCategory;
import com.buildsmart.siteops.notification.dto.NotificationResponse;

import java.util.List;

public interface NotificationService {

    /** Legacy – defaults to GENERAL category, no approvalId. */
    void createNotification(String userId, String taskId, String projectId, String message);

    /**
     * Full version – used by SiteOpsApprovalService so PM's notification
     * carries the category and the approvalId they need to act on.
     */
    void createNotification(String userId, String taskId, String projectId,
                            String message, NotificationCategory category);

    /**
     * Used internally when we also want to embed an approvalId in the notification
     * (e.g. the initial "approval required" notification sent to PM).
     */
    void createNotification(String userId, String taskId, String projectId,
                            String message, NotificationCategory category, String approvalId);

    List<NotificationResponse> getNotificationsByUserId(String userId);

    void markAsRead(String notificationId, String userId);
}



