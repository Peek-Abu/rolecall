package com.rolecall.job;

import java.time.Instant;
import java.util.List;

public record JobDto(
    long id,
    String company,
    String provider,
    String companyToken,
    String title,
    String location,
    String url,
    Instant postedAt,
    double score,
    List<String> matched) {}
