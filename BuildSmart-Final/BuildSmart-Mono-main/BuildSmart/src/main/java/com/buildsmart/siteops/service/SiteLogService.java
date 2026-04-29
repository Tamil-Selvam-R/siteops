package com.buildsmart.siteops.service;

import com.buildsmart.siteops.dto.PaginatedResponse;
import com.buildsmart.siteops.dto.SiteLogRequest;
import com.buildsmart.siteops.dto.SiteLogPhotoUploadResponse;
import com.buildsmart.siteops.dto.SiteLogResponse;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.util.List;

public interface SiteLogService {

    SiteLogPhotoUploadResponse uploadSiteLogPhoto(String logId, MultipartFile photo, String uploadedBy);

    SiteLogResponse createSiteLog(SiteLogRequest request, String submittedBy, String authorization);

    SiteLogResponse getSiteLogById(String logId);

    List<SiteLogResponse> getSiteLogsByProject(String projectId);

    List<SiteLogResponse> getSiteLogsByProjectAndDateRange(String projectId, LocalDate from, LocalDate to);

    SiteLogResponse getSiteLogByProjectAndDate(String projectId, LocalDate date);

    SiteLogResponse getLatestSiteLog(String projectId);

    PaginatedResponse<SiteLogResponse> getSiteLogsByProjectPaginated(
            String projectId, int pageNumber, int pageSize, String sortBy, String sortDirection);

    PaginatedResponse<SiteLogResponse> getSiteLogsByProjectAndDateRangePaginated(
            String projectId, LocalDate from, LocalDate to, int pageNumber, int pageSize, String sortBy, String sortDirection);
}
