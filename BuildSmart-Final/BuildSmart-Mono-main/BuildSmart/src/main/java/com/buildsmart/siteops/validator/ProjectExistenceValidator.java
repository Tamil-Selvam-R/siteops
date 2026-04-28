package com.buildsmart.siteops.validator;

import com.buildsmart.siteops.client.ProjectServiceClient;
import com.buildsmart.siteops.exception.ResourceNotFoundException;
import feign.FeignException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ProjectExistenceValidator {

    private final ProjectServiceClient projectServiceClient;

    public void ensureProjectExists(String projectId) {
        if (projectId == null || projectId.isBlank()) {
            throw new IllegalArgumentException("projectId is required.");
        }

        try {
            projectServiceClient.getProjectById(projectId);
        } catch (FeignException.NotFound ex) {
            throw new ResourceNotFoundException("Project not found: " + projectId);
        } catch (FeignException ex) {
            throw new IllegalStateException(
                    "Unable to validate project " + projectId + " right now. Please try again.");
        }
    }
}

