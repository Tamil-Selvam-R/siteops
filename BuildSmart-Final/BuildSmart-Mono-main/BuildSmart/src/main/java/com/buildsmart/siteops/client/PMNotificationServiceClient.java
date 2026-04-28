package com.buildsmart.siteops.client;

import com.buildsmart.siteops.client.dto.NotificationRequest;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * Feign client for SiteOps to call PM and create notifications.
 * Called when SE submits SiteLog, Issue, or ResourceRequest approval.
 * This ensures PM gets the notification in PM database.
 */
@FeignClient(
        name = "pm-notification-service",
        url = "${pm.service.url:http://localhost:9086}",
        path = "/api/notifications"
)
public interface PMNotificationServiceClient {

    /**
     * Send notification to PM service when SiteOps approval is created.
     * PM will create the notification in its own database.
     *
     * @param request NotificationRequest with userId, approvalId, message, etc.
     */
    @PostMapping("/receive-from-siteops")
    void notifyPMFromSiteOps(@RequestBody NotificationRequest request);
}

