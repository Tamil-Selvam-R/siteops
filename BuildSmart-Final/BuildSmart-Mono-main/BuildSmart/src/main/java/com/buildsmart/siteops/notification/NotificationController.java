package com.buildsmart.siteops.notification;

import com.buildsmart.siteops.notification.dto.NotificationResponse;
import com.buildsmart.siteops.validator.ProjectExistenceValidator;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping({"/api/siteops-notifications", "/api/notifications"})
@RequiredArgsConstructor
public class NotificationController {

    private final NotificationService notificationService;
    private final ProjectExistenceValidator projectExistenceValidator;

    @GetMapping("/{userId}")
    public ResponseEntity<List<NotificationResponse>> getByUser(@PathVariable String userId) {
        // If this is a PM inbox call (PM-{projectId}), validate the projectId exists first
        if (userId != null && userId.startsWith("PM-")) {
            String projectId = userId.substring(3); // strip "PM-"
            projectExistenceValidator.ensureProjectExists(projectId);
        }
        return ResponseEntity.ok(notificationService.getNotificationsByUserId(userId));
    }

    @PatchMapping("/{notificationId}/read")
    public ResponseEntity<Void> markAsRead(
            @PathVariable String notificationId,
            @RequestParam String userId) {
        notificationService.markAsRead(notificationId, userId);
        return ResponseEntity.noContent().build();
    }
}

