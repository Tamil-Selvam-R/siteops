package com.buildsmart.siteops.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.util.Map;

@FeignClient(name = "${feign.client.project-service.name:project-manager-service}",
             url  = "${feign.client.project-service.url:http://localhost:9086}",
             path = "${feign.client.project-service.path:/api/projects}")
public interface ProjectServiceClient {

    @GetMapping("/{projectId}")
    Map<String, Object> getProjectById(@PathVariable("projectId") String projectId);
}

