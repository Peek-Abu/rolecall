package com.rolecall.job;

import java.util.List;

public record SearchResponse(
    List<JobDto> jobs, int page, int pageSize, long total, boolean hasMore) {}
