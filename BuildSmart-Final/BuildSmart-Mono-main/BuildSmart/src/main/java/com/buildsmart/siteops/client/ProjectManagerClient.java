package com.buildsmart.siteops.client;

import com.buildsmart.siteops.client.dto.ProjectDto;
import com.buildsmart.siteops.client.fallback.ProjectManagerClientFallbackFactory;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;

/**
 * Feign client for the Project Manager service.
 * Uses Eureka service name "project-service" — no hardcoded URL.
 *
 * PM has server.servlet.context-path=/api, so all PM endpoints need the /api prefix.
 * The site engineer's JWT is forwarded so PM can authenticate via its JWT filter.
 * Resilience4j fallback is handled by ProjectManagerClientFallbackFactory.
 */
@FeignClient(name = "project-service", fallbackFactory = ProjectManagerClientFallbackFactory.class)
public interface ProjectManagerClient {

    @GetMapping("/api/notifications/siteops/project/{projectId}")
    ProjectDto getProject(
            @PathVariable("projectId") String projectId,
            @RequestHeader("Authorization") String authorization);

    @PostMapping("/api/notifications/siteops/site-log-submitted")
    void notifyPMSiteLogSubmitted(
            @RequestBody SiteLogNotificationPayload payload,
            @RequestHeader("Authorization") String authorization);

    @PostMapping("/api/notifications/siteops/issue-submitted")
    void notifyPMIssueSubmitted(
            @RequestBody IssueNotificationPayload payload,
            @RequestHeader("Authorization") String authorization);

    // ── Inner payload records ─────────────────────────────────────────────────

    record SiteLogNotificationPayload(
            String logId,
            String projectId,
            String submittedBy,
            String approvalId,
            String activitiesSummary
    ) {}

    record IssueNotificationPayload(
            String issueId,
            String projectId,
            String logId,
            String reportedBy,
            String severity,
            String description,
            String approvalId
    ) {}
}
