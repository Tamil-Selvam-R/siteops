package com.buildsmart.siteops.controller;

import com.buildsmart.siteops.dto.ResourceRequestCreateRequest;
import com.buildsmart.siteops.dto.ResourceRequestResponse;
import com.buildsmart.siteops.dto.PaginatedResponse;
import com.buildsmart.siteops.security.AuthenticationHelper;
import com.buildsmart.siteops.service.ResourceRequestService;
import com.buildsmart.siteops.util.PaginationUtil;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.util.List;
import java.util.Set;

/**
 * Resource Request endpoints.
 */
@RestController
@RequestMapping("/api/resource-requests")
@RequiredArgsConstructor
public class ResourceRequestController {

    private static final String DEFAULT_REQUEST_SORT = "requestedAt";
    private static final Set<String> ALLOWED_REQUEST_SORT_FIELDS = Set.of(
            "requestedAt", "requiredFrom", "requiredUntil", "status", "projectId", "requestId"
    );

    private final ResourceRequestService resourceRequestService;
    private final AuthenticationHelper authenticationHelper;

    @PostMapping
    public ResponseEntity<ResourceRequestResponse> create(
            @Valid @RequestBody ResourceRequestCreateRequest request,
            @RequestHeader("Authorization") String authorization) {

        // Extract requestedBy directly from JWT token (with module validation)
        String requestedBy = authenticationHelper.extractUserIdFromHeader(authorization);

        ResourceRequestResponse created = resourceRequestService.createRequest(request, requestedBy);
        return ResponseEntity
                .created(URI.create("/api/resource-requests/" + created.requestId()))
                .body(created);
    }

    @GetMapping("/{requestId}")
    public ResponseEntity<ResourceRequestResponse> getById(@PathVariable String requestId) {
        return ResponseEntity.ok(resourceRequestService.getRequestById(requestId));
    }

    @GetMapping("/project/{projectId}")
    public ResponseEntity<List<ResourceRequestResponse>> byProject(@PathVariable String projectId) {
        return ResponseEntity.ok(resourceRequestService.getRequestsByProject(projectId));
    }

    /**
     * GET /api/resource-requests/paginated/project/{projectId}
     * Get paginated resource requests for a project.
     */
    @GetMapping("/paginated/project/{projectId}")
    public ResponseEntity<PaginatedResponse<ResourceRequestResponse>> byProjectPaginated(
            @PathVariable String projectId,
            @RequestParam(defaultValue = "0") int pageNumber,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(defaultValue = "requestedAt") String sortBy,
            @RequestParam(defaultValue = "DESC") String sortDirection) {

        String safeSortBy = PaginationUtil.normalizeSortBy(sortBy, ALLOWED_REQUEST_SORT_FIELDS, DEFAULT_REQUEST_SORT);

        PaginatedResponse<ResourceRequestResponse> result =
                resourceRequestService.getRequestsByProjectPaginated(
                        projectId, pageNumber, pageSize, safeSortBy, sortDirection);
        return ResponseEntity.ok(result);
    }

    @GetMapping("/project/{projectId}/pending")
    public ResponseEntity<List<ResourceRequestResponse>> pendingByProject(@PathVariable String projectId) {
        return ResponseEntity.ok(resourceRequestService.getPendingRequestsByProject(projectId));
    }

    /**
     * GET /api/resource-requests/paginated/project/{projectId}/pending
     * Get paginated pending resource requests for a project.
     */
    @GetMapping("/paginated/project/{projectId}/pending")
    public ResponseEntity<PaginatedResponse<ResourceRequestResponse>> pendingByProjectPaginated(
            @PathVariable String projectId,
            @RequestParam(defaultValue = "0") int pageNumber,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(defaultValue = "requestedAt") String sortBy,
            @RequestParam(defaultValue = "DESC") String sortDirection) {

        String safeSortBy = PaginationUtil.normalizeSortBy(sortBy, ALLOWED_REQUEST_SORT_FIELDS, DEFAULT_REQUEST_SORT);

        PaginatedResponse<ResourceRequestResponse> result =
                resourceRequestService.getPendingRequestsByProjectPaginated(
                        projectId, pageNumber, pageSize, safeSortBy, sortDirection);
        return ResponseEntity.ok(result);
    }

    @GetMapping("/by-engineer/{requestedBy}")
    public ResponseEntity<List<ResourceRequestResponse>> byEngineer(@PathVariable String requestedBy) {
        return ResponseEntity.ok(resourceRequestService.getRequestsByEngineer(requestedBy));
    }

    /**
     * GET /api/resource-requests/paginated/by-engineer/{requestedBy}
     * Get paginated resource requests by engineer.
     */
    @GetMapping("/paginated/by-engineer/{requestedBy}")
    public ResponseEntity<PaginatedResponse<ResourceRequestResponse>> byEngineerPaginated(
            @PathVariable String requestedBy,
            @RequestParam(defaultValue = "0") int pageNumber,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(defaultValue = "requestedAt") String sortBy,
            @RequestParam(defaultValue = "DESC") String sortDirection) {

        String safeSortBy = PaginationUtil.normalizeSortBy(sortBy, ALLOWED_REQUEST_SORT_FIELDS, DEFAULT_REQUEST_SORT);

        PaginatedResponse<ResourceRequestResponse> result =
                resourceRequestService.getRequestsByEngineerPaginated(
                        requestedBy, pageNumber, pageSize, safeSortBy, sortDirection);
        return ResponseEntity.ok(result);
    }

    @GetMapping("/by-log/{logId}")
    public ResponseEntity<List<ResourceRequestResponse>> byLog(@PathVariable String logId) {
        return ResponseEntity.ok(resourceRequestService.getRequestsByLog(logId));
    }

    /**
     * GET /api/resource-requests/paginated/by-log/{logId}
     * Get paginated resource requests by log.
     */
    @GetMapping("/paginated/by-log/{logId}")
    public ResponseEntity<PaginatedResponse<ResourceRequestResponse>> byLogPaginated(
            @PathVariable String logId,
            @RequestParam(defaultValue = "0") int pageNumber,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(defaultValue = "requestedAt") String sortBy,
            @RequestParam(defaultValue = "DESC") String sortDirection) {

        String safeSortBy = PaginationUtil.normalizeSortBy(sortBy, ALLOWED_REQUEST_SORT_FIELDS, DEFAULT_REQUEST_SORT);

        PaginatedResponse<ResourceRequestResponse> result =
                resourceRequestService.getRequestsByLogPaginated(
                        logId, pageNumber, pageSize, safeSortBy, sortDirection);
        return ResponseEntity.ok(result);
    }

    /**
     * POST /api/resource-requests/{requestId}/cancel
     * Site Engineer withdraws a PENDING request before PM acts.
     * PM approve/reject is now handled via POST /api/siteops-approvals/{approvalId}/approve|reject
     */
    @PostMapping("/{requestId}/cancel")
    public ResponseEntity<ResourceRequestResponse> cancel(
            @PathVariable String requestId,
            @RequestParam String cancelledBy) {
        return ResponseEntity.ok(resourceRequestService.cancelRequest(requestId, cancelledBy));
    }
}
