package com.rolecall.job;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/v1")
public class JobSearchController {

  private final JobSearchService search;

  public JobSearchController(JobSearchService search) {
    this.search = search;
  }

  @GetMapping("/jobs")
  public SearchResponse jobs(
      @RequestParam(required = false) String include,
      @RequestParam(required = false) String exclude,
      @RequestParam(required = false) String location,
      @RequestParam(required = false) String since,
      @RequestParam(required = false) String sort,
      @RequestParam(defaultValue = "true") boolean openOnly,
      @RequestParam(defaultValue = "1") int page,
      @RequestParam(defaultValue = "25") int pageSize) {
    return search.search(
        csv(include), csv(exclude), csv(location),
        parseSince(since),
        SortOrder.parse(sort),
        openOnly,
        Math.max(1, page),
        Math.min(Math.max(1, pageSize), 50));
  }

  private static List<String> csv(String value) {
    if (value == null || value.isBlank()) return List.of();
    return Arrays.stream(value.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
  }

  /** Accepts "7d" / "30d" style windows or an ISO date (2026-07-01). */
  static Instant parseSince(String since) {
    if (since == null || since.isBlank()) return null;
    String s = since.trim().toLowerCase();
    try {
      if (s.matches("\\d+d")) {
        long days = Long.parseLong(s.substring(0, s.length() - 1));
        return Instant.now().minus(days, ChronoUnit.DAYS);
      }
      return LocalDate.parse(s).atStartOfDay(ZoneOffset.UTC).toInstant();
    } catch (DateTimeParseException | NumberFormatException e) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid 'since' value");
    }
  }
}
