package com.buildsmart.siteops.notification;

import com.buildsmart.siteops.enums.NotificationCategory;
import com.buildsmart.siteops.exception.ResourceNotFoundException;
import com.buildsmart.siteops.notification.dto.NotificationResponse;
import com.buildsmart.siteops.util.IdGeneratorUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class NotificationServiceImpl implements NotificationService {

    private final NotificationRepository notificationRepository;

    /* ── Legacy (defaults: GENERAL category, no approvalId) ──────────── */
    @Override
    @Transactional
    public void createNotification(String userId, String taskId, String projectId, String message) {
        createNotification(userId, taskId, projectId, message, NotificationCategory.GENERAL, null);
    }

    /* ── With category, no approvalId ────────────────────────────────── */
    @Override
    @Transactional
    public void createNotification(String userId, String taskId, String projectId,
                                   String message, NotificationCategory category) {
        createNotification(userId, taskId, projectId, message, category, null);
    }

    /* ── Full version with category + approvalId ─────────────────────── */
    @Override
    @Transactional
    public void createNotification(String userId, String taskId, String projectId,
                                   String message, NotificationCategory category, String approvalId) {
        NotificationEntity last = notificationRepository.findTopByOrderByNotificationIdDesc();
        NotificationEntity notification = new NotificationEntity();
        notification.setNotificationId(
                IdGeneratorUtil.nextNotificationId(last == null ? null : last.getNotificationId()));
        notification.setUserId(userId);
        notification.setMessage(message);
        notification.setCreatedDate(LocalDateTime.now());
        notification.setRead(false);
        notification.setTaskId(taskId);
        notification.setProjectId(projectId);
        notification.setCategory(category != null ? category : NotificationCategory.GENERAL);
        notification.setApprovalId(approvalId);
        notificationRepository.save(notification);
    }

    @Override
    @Transactional(readOnly = true)
    public List<NotificationResponse> getNotificationsByUserId(String userId) {
        if (userId == null || userId.isBlank()) {
            throw new IllegalArgumentException("userId is required.");
        }
        List<NotificationEntity> notifications =
                notificationRepository.findByUserIdOrderByCreatedDateDesc(userId);
        if (notifications.isEmpty()) {
            throw new ResourceNotFoundException(
                    "No notifications found for userId: " + userId
                    + ". Make sure the userId is correct (PM inbox format: PM-{projectId}, e.g. PM-BSPR001).");
        }
        return notifications.stream().map(this::toResponse).toList();
    }

    @Override
    @Transactional
    public void markAsRead(String notificationId, String userId) {
        NotificationEntity notification = notificationRepository.findById(notificationId)
                .orElseThrow(() -> new ResourceNotFoundException("Notification not found: " + notificationId));
        if (!notification.getUserId().equals(userId)) {
            throw new ResourceNotFoundException("Notification not found: " + notificationId);
        }
        notification.setRead(true);
        notificationRepository.save(notification);
    }

    private NotificationResponse toResponse(NotificationEntity entity) {
        return new NotificationResponse(
                entity.getNotificationId(),
                entity.getUserId(),
                entity.getMessage(),
                entity.getCreatedDate(),
                entity.isRead(),
                entity.getTaskId(),
                entity.getProjectId(),
                entity.getCategory(),
                entity.getApprovalId()
        );
    }
}



